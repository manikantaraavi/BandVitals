import Foundation

/// The Noise REP wire format, the same as RepProtocol.kt in the Android app.
/// Only the commands listed here can be sent. Others can make the band delete data, unbind, restart or change settings.
enum Rep {
    enum Command: UInt64, CaseIterable { case info = 32, battery = 33, index = 112, series = 113, live = 164 }
    static let liveReport = 165
    static let steps = 0, heart = 2, sleep = 15
    static let chunk = 242

    // MARK: Protobuf
    struct Field { let n: Int; let v: UInt64; let b: [UInt8]? }

    /// Nil if it isn't a well-formed message.
    static func parse(_ d: [UInt8]) -> [Field]? {
        var i = 0
        func varint() -> UInt64? {
            var r: UInt64 = 0, shift: UInt64 = 0
            while i < d.count && shift < 64 { let x = d[i]; i += 1; r |= UInt64(x & 0x7f) << shift; if x & 0x80 == 0 { return r }; shift += 7 }
            return nil
        }
        var out: [Field] = []
        while i < d.count {
            guard let tag = varint() else { return nil }
            let n = tag >> 3; guard n > 0, n < 536_870_912 else { return nil }
            switch tag & 7 {
            case 0: guard let v = varint() else { return nil }; out.append(Field(n: Int(n), v: v, b: nil))
            case 1: guard i + 8 <= d.count else { return nil }; i += 8
            case 5: guard i + 4 <= d.count else { return nil }; i += 4
            case 2: guard let l = varint(), l <= UInt64(d.count - i) else { return nil }
                out.append(Field(n: Int(n), v: 0, b: Array(d[i..<(i + Int(l))]))); i += Int(l)
            default: return nil
            }
        }
        return out
    }
    static func varint(_ v: UInt64) -> [UInt8] { var x = v; var o: [UInt8] = []; repeat { let b = UInt8(x & 0x7f); x >>= 7; o.append(x != 0 ? b | 0x80 : b) } while x != 0; return o }
    static func int(_ n: UInt64, _ v: UInt64) -> [UInt8] { varint(n * 8) + varint(v) }
    static func sub(_ n: UInt64, _ b: [UInt8]) -> [UInt8] { varint(n * 8 + 2) + varint(UInt64(b.count)) + b }

    // MARK: Requests
    private static func command(_ c: Command, _ body: [UInt8] = []) -> [UInt8] { int(1, c.rawValue) + body }
    static func info() -> [UInt8] { command(.info) }
    static func battery() -> [UInt8] { command(.battery) }
    static func live(_ on: Bool) -> [UInt8] { command(.live, sub(12, int(3, on ? 0 : 1))) }
    struct Day: Equatable { let y: Int, m: Int, d: Int
        static func of(_ date: Date, _ zone: TimeZone = .current) -> Day { var c = Calendar(identifier: .gregorian); c.timeZone = zone; let p = c.dateComponents([.year, .month, .day], from: date); return Day(y: p.year!, m: p.month!, d: p.day!) } }
    /// The band only answers for day starts, so the time is always 00:00:00.
    static func series(_ day: Day, _ metric: Int) -> [UInt8] {
        let date = int(1, UInt64(day.y)) + int(2, UInt64(day.m)) + int(3, UInt64(day.d)) + int(4, 0) + int(5, 0) + int(6, 0)
        return command(.series, sub(9, sub(1, sub(1, date) + int(2, UInt64(metric)))))
    }
    /// The first frame says how many numbered chunks follow.
    static func start(_ n: Int) -> [UInt8] { [0, 0, 0, 0, UInt8(n & 0xff), UInt8(n >> 8 & 0xff)] }
    static func chunks(_ m: [UInt8], _ size: Int = chunk) -> [[UInt8]] {
        stride(from: 0, to: m.count, by: size).enumerated().map { i, at in [UInt8((i + 1) & 0xff), UInt8((i + 1) >> 8 & 0xff)] + m[at..<min(at + size, m.count)] }
    }
    static let ackStart: [UInt8] = [0, 0, 1, 1], ackEnd: [UInt8] = [0, 0, 1, 0]

    /// Puts one channel's incoming transfers together. Chunks may arrive out of order.
    struct Assembler {
        struct Out { var reply: [UInt8]?; var message: [UInt8]?; var ack: Int? }
        private var total = 0, parts: [Int: [UInt8]] = [:]
        mutating func feed(_ f: [UInt8]) -> Out {
            guard f.count >= 2 else { return Out() }
            let seq = Int(f[0]) | Int(f[1]) << 8
            if seq == 0 {
                if f.count >= 6 && f[2] == 0 && f[3] == 0 { total = Int(f[4]) | Int(f[5]) << 8; parts = [:]; return Out(reply: total > 0 ? Rep.ackStart : nil) }
                return f.count >= 4 && f[2] == 1 ? Out(ack: Int(f[3])) : Out()
            }
            guard seq <= total else { return Out() }
            parts[seq] = Array(f[2...])
            guard parts.count >= total else { return Out() }
            let whole = (1...total).flatMap { parts[$0] ?? [] }
            total = 0; parts = [:]
            return Out(reply: Rep.ackEnd, message: whole)
        }
    }

    // MARK: Replies
    static func type(_ m: [UInt8]) -> Int? { parse(m)?.num(1).map { Int(truncatingIfNeeded: $0) } }
    struct Info { let firmware: String, model: String }
    /// The serial number and address are also in this reply. They aren't needed, so they aren't kept.
    static func info(_ m: [UInt8]) -> Info? { parse(m)?.msg(4)?.msg(1).map { Info(firmware: String(decoding: $0.bytes(1) ?? [], as: UTF8.self), model: String(decoding: $0.bytes(4) ?? [], as: UTF8.self)) } }
    struct Battery: Equatable { let percent: Int, charge: Int }
    private static func battery(_ f: [Field]?) -> Battery? { guard let f, let p = f.num(1), (1...100).contains(p) else { return nil }; return Battery(percent: Int(p), charge: Int(truncatingIfNeeded: f.num(2) ?? 0)) }
    static func battery(_ m: [UInt8]) -> Battery? { battery(parse(m)?.msg(4)?.msg(2)) }
    static func liveBattery(_ m: [UInt8]) -> Battery? { battery(parse(m)?.msg(12)?.msg(4)?.msg(7)) }
    static func livePulse(_ m: [UInt8]) -> Int? { parse(m)?.msg(12)?.msg(4)?.num(4).flatMap { (25...240).contains($0) ? Int($0) : nil } }
    static func liveSteps(_ m: [UInt8]) -> Int? { parse(m)?.msg(12)?.msg(4).flatMap { let n = $0.num(1) ?? 0; return n <= 200_000 ? Int(n) : nil } }

    struct Series { let day: Day, metric: Int, body: [Field] }
    static func series(_ m: [UInt8]) -> Series? {
        for f in parse(m)?.msg(9) ?? [] {
            guard let b = f.b, let body = parse(b), let entry = body.msg(1), let d = entry.msg(1), let y = d.num(1), let mo = d.num(2), let da = d.num(3), y < 10_000, mo <= 12, da <= 31 else { continue }
            return Series(day: Day(y: Int(y), m: Int(mo), d: Int(da)), metric: Int(truncatingIfNeeded: entry.num(2) ?? 0), body: body)
        }
        return nil
    }
    static func steps(_ s: Series) -> Int {
        let b = s.body.bytes(3) ?? []
        let sum = stride(from: 0, to: b.count - b.count % 2, by: 2).reduce(0) { t, i in let v = Int(b[i]) << 8 | Int(b[i + 1]); return t + (v == 0xffff ? 0 : v) }
        return max(Int(min(s.body.num(9) ?? 0, 200_000)), sum)
    }
    struct Night: Equatable { let start: Date, end: Date, hours: Double }
    static func night(_ s: Series) -> Night? {
        let f = s.body; let moments: ClosedRange<UInt64> = 1_600_000_001...4_102_444_800
        guard (f.num(2) ?? 0) != 0, let a = f.num(3), let b = f.num(4), moments.contains(a), moments.contains(b), b > a else { return nil }
        func h(_ n: Int) -> Double { Double(f.num(n) ?? 0) / 3600 }
        let span = Double(b - a) / 3600, staged = h(11) + h(12) + h(13); let asleep = staged > 0 ? staged : h(5)
        guard (0.5...18).contains(span), asleep >= 0.25, asleep <= span * 1.1 else { return nil }
        return Night(start: Date(timeIntervalSince1970: Double(a)), end: Date(timeIntervalSince1970: Double(b)), hours: asleep)
    }
}

extension Array where Element == Rep.Field {
    func num(_ n: Int) -> UInt64? { first { $0.n == n && $0.b == nil }?.v }
    func bytes(_ n: Int) -> [UInt8]? { first { $0.n == n && $0.b != nil }?.b }
    func msg(_ n: Int) -> [Rep.Field]? { bytes(n).flatMap(Rep.parse) }
}
