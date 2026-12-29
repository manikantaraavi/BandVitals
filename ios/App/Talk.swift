import Foundation

struct Problem: LocalizedError { let words: String; init(_ w: String) { words = w }; var errorDescription: String? { words } }

/// Hands values from Bluetooth to the one task that waits for them.
@MainActor final class Box<T> {
    private var items: [T] = [], waiter: (id: Int, go: CheckedContinuation<T?, Never>)?, count = 0
    private(set) var closed = false
    func put(_ x: T) { guard !closed else { return }; if let w = waiter { waiter = nil; w.go.resume(returning: x) } else { items.append(x) } }
    func clear() { items = [] }
    func close() { closed = true; let w = waiter; waiter = nil; w?.go.resume(returning: nil) }
    /// Nil after [seconds], or when it is closed.
    func take(_ seconds: Double) async -> T? {
        if !items.isEmpty { return items.removeFirst() }
        if closed { return nil }
        count += 1; let id = count
        return await withCheckedContinuation { go in
            waiter = (id, go)
            Task { try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000)); if let w = self.waiter, w.id == id { self.waiter = nil; w.go.resume(returning: nil) } }
        }
    }
}

enum Side: Hashable { case reply, command }

/// One conversation with the band: sends a request in chunks, answers its transfers and waits for the reply.
@MainActor final class Talk {
    let messages = Box<[UInt8]>()
    private let acks = Box<Int>(), inbox = Box<(Side, [UInt8])>()
    private let size: Int, write: (Side, [UInt8]) async throws -> Void
    private var pump: Task<Void, Never>?
    var closed: Bool { messages.closed }

    /// [room] is the longest write the link can carry.
    init(room: Int, write: @escaping (Side, [UInt8]) async throws -> Void) {
        size = max(16, min(Rep.chunk, room - 2)); self.write = write
        pump = Task { [weak self] in
            var parts: [Side: Rep.Assembler] = [:]
            while let me = self, !me.closed {
                guard let (side, f) = await me.inbox.take(5) else { continue }
                let o = parts[side, default: Rep.Assembler()].feed(f)
                if let a = o.ack { me.acks.put(a) }
                if let r = o.reply { do { try await me.write(side, r) } catch { me.close() } }
                if let m = o.message { me.messages.put(m) }
            }
        }
    }
    func feed(_ side: Side, _ f: [UInt8]) { inbox.put((side, f)) }
    func close() { inbox.close(); acks.close(); messages.close(); pump?.cancel() }

    func send(_ m: [UInt8]) async throws {
        for attempt in 1...3 {
            guard !closed else { throw Problem("The band disconnected. Close NoiseFit completely, keep the band close and try again.") }
            acks.clear()
            let parts = Rep.chunks(m, size)
            try await write(.command, Rep.start(parts.count))
            if await acks.take(5) == 1 {
                for p in parts { try await write(.command, p) }
                if await acks.take(5) == 0 { return }
            }
            if !closed && attempt < 3 { try? await Task.sleep(nanoseconds: UInt64(attempt) * 1_500_000_000) }
        }
        throw Problem(closed ? "The band disconnected. Close NoiseFit completely, keep the band close and try again." : "The band is busy. Close NoiseFit completely and try again.")
    }
    /// Nil if the band doesn't answer.
    func ask(_ m: [UInt8], _ type: Rep.Command, matches: ([UInt8]) -> Bool = { _ in true }) async throws -> [UInt8]? {
        messages.clear(); try await send(m)
        let until = Date().addingTimeInterval(15)
        while Date() < until, !closed { if let r = await messages.take(max(0.1, until.timeIntervalSinceNow)), Rep.type(r) == Int(type.rawValue), matches(r) { return r } }
        return nil
    }
}

/// A made-up band, for the example in the app and for the tests. It answers as a real one does.
@MainActor final class FakeBand {
    private(set) var asked: [[UInt8]] = []
    var silent = false, day = Rep.Day.of(Date())
    weak var talk: Talk?
    private var parts = Rep.Assembler(), beats: Task<Void, Never>?
    func write(_ side: Side, _ f: [UInt8]) {
        guard side == .command, !silent else { return }
        let o = parts.feed(f)
        if let r = o.reply { talk?.feed(.command, r) }
        if let m = o.message { asked.append(m); answer(m) }
    }
    private func say(_ m: [UInt8]) { let c = Rep.chunks(m); talk?.feed(.reply, Rep.start(c.count)); c.forEach { talk?.feed(.reply, $0) } }
    private func record(_ metric: Int, _ body: [UInt8]) -> [UInt8] {
        let date = Rep.int(1, UInt64(day.y)) + Rep.int(2, UInt64(day.m)) + Rep.int(3, UInt64(day.d))
        return Rep.int(1, 113) + Rep.sub(9, Rep.sub(6, Rep.sub(1, Rep.sub(1, date) + Rep.int(2, UInt64(metric))) + body))
    }
    private func answer(_ m: [UInt8]) {
        switch Rep.type(m) {
        case 32: say(Rep.int(1, 32) + Rep.sub(4, Rep.sub(1, Rep.sub(1, Array("1.0".utf8)) + Rep.sub(4, Array("Example".utf8)))))
        case 33: say(Rep.int(1, 33) + Rep.sub(4, Rep.sub(2, Rep.int(1, 82) + Rep.int(2, 2))))
        case 113:
            let metric = Rep.parse(m)?.msg(9)?.msg(1)?.num(2) ?? 0; var c = Calendar(identifier: .gregorian); c.timeZone = .current
            let wake = UInt64(c.date(from: DateComponents(year: day.y, month: day.m, day: day.d, hour: 6, minute: 51))!.timeIntervalSince1970)
            say(metric == 15 ? record(15, Rep.int(2, 1) + Rep.int(3, wake - 27_720) + Rep.int(4, wake) + Rep.int(11, 15_840) + Rep.int(12, 4_680) + Rep.int(13, 5_760)) : record(0, Rep.int(9, 6_420)))
        case 164:
            beats?.cancel()
            if Rep.parse(m)?.msg(12)?.num(3) == 0 { beats = Task { [weak self] in for i in 0... { guard let me = self, !Task.isCancelled else { return }
                me.say(Rep.int(1, 165) + Rep.sub(12, Rep.sub(4, Rep.int(1, UInt64(6_420 + i)) + Rep.int(4, UInt64(68 + i % 5)))))
                try? await Task.sleep(nanoseconds: 1_000_000_000) } } }
        default: break
        }
    }
}
