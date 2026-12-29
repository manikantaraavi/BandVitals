import CoreBluetooth
import UIKit

/// The things a tester can report on, in the order they happen.
enum Step: String, CaseIterable { case bluetooth = "Bluetooth allowed", found = "Band found", connected = "Connected", answered = "Band answered", battery = "Battery read", sleep = "Last night read", steps = "Steps read", pulse = "Live heart rate" }

@MainActor final class Band: NSObject, ObservableObject {
    @Published private(set) var words = "Put the band on and keep it close. Close NoiseFit first."
    @Published private(set) var trouble: String?
    @Published private(set) var busy = false
    @Published private(set) var done: Set<Step> = []
    @Published private(set) var battery: Rep.Battery?
    @Published private(set) var pulse: Int?
    @Published private(set) var steps: Int?
    @Published private(set) var night: Rep.Night?
    @Published private(set) var info: Rep.Info?
    @Published private(set) var example = false

    private static func id(_ s: String) -> CBUUID { CBUUID(string: "16186F0\(s)-0000-1000-8000-00807F9B34FB") }
    private let service = Band.id("0"), reply = Band.id("1"), command = Band.id("2"), files = Band.id("3")
    private var central: CBCentralManager?, peripheral: CBPeripheral?, channels: [CBUUID: CBCharacteristic] = [:]
    private var power = Box<CBManagerState>(), seen = Box<CBPeripheral>(), events = Box<Error?>(), ready = Box<Void>()
    private var talk: Talk?, fake: FakeBand?, wanted = false
    /// The band was asked to stream and hasn't been told to stop yet, even if iOS closed the app in between.
    private var streaming: Bool { get { UserDefaults.standard.bool(forKey: "streaming") } set { UserDefaults.standard.set(newValue, forKey: "streaming") } }

    func start(example: Bool = false) {
        guard !busy else { return }
        busy = true; wanted = true; trouble = nil; done = []; battery = nil; pulse = nil; steps = nil; night = nil; info = nil; self.example = example
        UIApplication.shared.isIdleTimerDisabled = true
        Task {
            // A few seconds to say goodbye if you leave the app.
            do { let t = try await example ? openExample() : open(); talk = t; try await read(t, band: !example) }
            catch { if wanted { trouble = error.localizedDescription } }
            await close()
            words = trouble == nil ? "Stopped. The band is free again." : "That didn't work yet."
            busy = false; UIApplication.shared.isIdleTimerDisabled = false
        }
    }
    func stop() {
        guard busy, wanted else { return }
        wanted = false; words = "Stopping…"
        var task = UIBackgroundTaskIdentifier.invalid
        task = UIApplication.shared.beginBackgroundTask { UIApplication.shared.endBackgroundTask(task); task = .invalid }
        Task { while busy { try? await Task.sleep(nanoseconds: 200_000_000) }; if task != .invalid { UIApplication.shared.endBackgroundTask(task) } }
    }

    private func check() throws { if !wanted { throw Problem("Stopped") } }

    private func openExample() -> Talk {
        let f = FakeBand(); fake = f; let t = Talk(room: 244) { s, b in f.write(s, b) }; f.talk = t
        done.formUnion([.bluetooth, .found, .connected]); return t
    }

    private func open() async throws -> Talk {
        words = "Checking Bluetooth…"
        power = Box(); seen = Box(); events = Box(); ready = Box(); channels = [:]
        if central == nil { central = CBCentralManager(delegate: self, queue: nil) }
        let c = central!; let limit = Date().addingTimeInterval(60)
        while c.state != .poweredOn { try check()
            switch c.state {
            case .unauthorized: throw Problem("Bluetooth isn't allowed. Open Settings, Apps, BandVitals Test and turn Bluetooth on.")
            case .unsupported: throw Problem("This device has no Bluetooth that can reach the band.")
            case .poweredOff: words = "Turn Bluetooth on."
            default: break }
            if Date() > limit { throw Problem("Turn Bluetooth on and try again.") }
            _ = await power.take(1) }
        done.insert(.bluetooth); try check()
        words = "Looking for your band. This can take 45 seconds."
        let p = try await find(c); peripheral = p; p.delegate = self
        done.insert(.found); words = "Connecting…"
        c.connect(p)
        try await wait("connect", 20)
        p.discoverServices([service]); try await wait("services", 20)
        guard let s = p.services?.first(where: { $0.uuid == service }) else { throw Problem("This band doesn't have the Noise REP data service.") }
        p.discoverCharacteristics([reply, command, files], for: s); try await wait("channels", 20)
        for x in s.characteristics ?? [] { channels[x.uuid] = x }
        guard channels[command] != nil, channels[reply] != nil else { throw Problem("The band's data channel is missing.") }
        let t = Talk(room: p.maximumWriteValueLength(for: .withoutResponse)) { [weak self] side, b in try await self?.write(side, b) }
        talk = t
        for u in [reply, command, files] { if let x = channels[u], x.properties.contains(.notify) || x.properties.contains(.indicate) { p.setNotifyValue(true, for: x); try await wait("listening", 10) } }
        done.insert(.connected)
        return t
    }
    private func find(_ c: CBCentralManager) async throws -> CBPeripheral {
        // While NoiseFit holds the band it doesn't show itself in a search, but iOS still lists it here.
        if let p = c.retrieveConnectedPeripherals(withServices: [service]).first { return p }
        c.scanForPeripherals(withServices: nil); defer { c.stopScan() }
        let until = Date().addingTimeInterval(45)
        while Date() < until { try check(); if let p = await seen.take(1) { return p } }
        throw Problem("Band not found. Put it on its charging dock until the light flashes blue, turn Bluetooth off on any other phone it uses, then try again.")
    }
    private func wait(_ what: String, _ seconds: Double) async throws {
        guard let e = await events.take(seconds) else { throw Problem("The band stopped responding (\(what)). Keep it close and try again.") }
        if let e { throw Problem("The band refused (\(what)): \(e.localizedDescription)") }
        try check()
    }
    private func write(_ side: Side, _ b: [UInt8]) async throws {
        guard let p = peripheral, let x = channels[side == .command ? command : reply] else { throw Problem("The band disconnected.") }
        let until = Date().addingTimeInterval(5)
        while !p.canSendWriteWithoutResponse { if p.state != .connected || Date() > until { throw Problem("The band disconnected.") }; _ = await ready.take(0.5) }
        p.writeValue(Data(b), for: x, type: .withoutResponse)
    }

    private func read(_ t: Talk, band: Bool) async throws {
        if band && streaming { try? await t.send(Rep.live(false)); streaming = false }
        words = "Reading your band…"
        guard let hello = try await t.ask(Rep.info(), .info) else { throw Problem("Connected, but the band didn't answer. Close NoiseFit completely and try again.") }
        info = Rep.info(hello); done.insert(.answered); try check()
        if let b = try await t.ask(Rep.battery(), .battery).flatMap(Rep.battery) { battery = b; done.insert(.battery) }; try check()
        let today = Rep.Day.of(Date())
        func stored(_ metric: Int) async throws -> Rep.Series? {
            try await t.ask(Rep.series(today, metric), .series) { r in Rep.series(r).map { $0.metric == metric && $0.day == today } ?? true }.flatMap(Rep.series) }
        if let s = try await stored(Rep.sleep) { done.insert(.sleep); night = Rep.night(s) }; try check()
        if let s = try await stored(Rep.steps) { done.insert(.steps); steps = Rep.steps(s) }; try check()
        words = "Waiting for your heart rate…"
        var last = Date()
        while wanted && !t.closed {
            if band { streaming = true }
            try await t.send(Rep.live(true))
            let until = Date().addingTimeInterval(10)
            while wanted, !t.closed, Date() < until {
                guard let m = await t.messages.take(1) else { continue }
                guard Rep.type(m) == Rep.liveReport else { continue }
                if let b = Rep.liveBattery(m) { battery = b; done.insert(.battery) }
                if let s = Rep.liveSteps(m), s > 0 { steps = max(s, steps ?? 0); done.insert(.steps) }
                if let h = Rep.livePulse(m) { pulse = h; last = Date(); done.insert(.pulse); words = "Live from your band" }
            }
            // A single empty report is normal. Half a minute without a pulse means the band is off.
            if Date().timeIntervalSince(last) > 30 { pulse = nil; words = "Connected, but no pulse. Is the band on your wrist?" }
        }
        if wanted { throw Problem("The band disconnected. Keep it close and try again.") }
    }
    private func close() async {
        if let t = talk, !t.closed, streaming || example { if (try? await t.send(Rep.live(false))) != nil { streaming = false } }
        talk?.close(); talk = nil; fake = nil; pulse = nil
        if let p = peripheral { central?.cancelPeripheralConnection(p) }; peripheral = nil; channels = [:]
    }

    /// What a tester can send back. It holds no health numbers, serial number or address.
    var report: String {
        var u = utsname(); uname(&u); let model = withUnsafeBytes(of: &u.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "?"
        return (["BandVitals iPhone test \(v)\(example ? " (example, no band)" : "")", "\(model), iOS \(UIDevice.current.systemVersion)", "Band: \(info.map { "\($0.model) \($0.firmware)" } ?? "unknown")"]
            + Step.allCases.map { "\(done.contains($0) ? "OK" : "--")  \($0.rawValue)" } + (trouble.map { ["Message: \($0)"] } ?? [])).joined(separator: "\n")
    }
}

extension Band: @preconcurrency CBCentralManagerDelegate, @preconcurrency CBPeripheralDelegate {
    func centralManagerDidUpdateState(_ c: CBCentralManager) { power.put(c.state); if c.state != .poweredOn { lost() } }
    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral, advertisementData a: [String: Any], rssi: NSNumber) {
        let name = (a[CBAdvertisementDataLocalNameKey] as? String ?? p.name ?? "").lowercased()
        if name.range(of: "^(noise[ _]?rep|luna)", options: .regularExpression) != nil { seen.put(p) }
    }
    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) { if p === peripheral { events.put(nil) } }
    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) { if p === peripheral { events.put(error ?? Problem("no connection")) } }
    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) { if p === peripheral { lost() } }
    private func lost() { events.close(); ready.close(); talk?.close() }
    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) { events.put(error) }
    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) { events.put(error) }
    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor x: CBCharacteristic, error: Error?) { events.put(error) }
    func peripheralIsReady(toSendWriteWithoutResponse p: CBPeripheral) { ready.put(()) }
    func peripheral(_ p: CBPeripheral, didUpdateValueFor x: CBCharacteristic, error: Error?) {
        // Workout files belong to NoiseFit: we never ask for them, so we don't answer for it either.
        guard p === peripheral, error == nil, let v = x.value, x.uuid == reply || x.uuid == command else { return }
        talk?.feed(x.uuid == command ? .command : .reply, [UInt8](v))
    }
}
