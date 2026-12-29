import XCTest
@testable import BandVitals

@MainActor final class RepTests: XCTestCase {
    private func hex(_ b: [UInt8]) -> String { b.map { String(format: "%02x", $0) }.joined() }
    private let day = Rep.Day(y: 2026, m: 12, d: 23)

    func testRequestsAreTheSameBytesAsOnAndroid() {
        XCTAssertEqual("0820", hex(Rep.info())); XCTAssertEqual("0821", hex(Rep.battery()))
        XCTAssertEqual("08714a130a110a0d08ea0f100c18172000280030001002", hex(Rep.series(day, 2)))
        XCTAssertEqual("08a40162021800", hex(Rep.live(true))); XCTAssertEqual("08a40162021801", hex(Rep.live(false)))
    }
    func testOnlySafeCommandsExist() { XCTAssertEqual([32, 33, 112, 113, 164], Rep.Command.allCases.map(\.rawValue)) }
    func testChunksOutOfOrder() {
        let m = (0..<600).map { UInt8($0 & 0xff) }, c = Rep.chunks(m); var a = Rep.Assembler()
        XCTAssertEqual(3, c.count); XCTAssertEqual(Rep.ackStart, a.feed(Rep.start(3)).reply)
        XCTAssertNil(a.feed(c[1]).message); XCTAssertNil(a.feed(c[1]).message); XCTAssertNil(a.feed(c[2]).message)
        let o = a.feed(c[0]); XCTAssertEqual(m, o.message); XCTAssertEqual(Rep.ackEnd, o.reply); XCTAssertEqual(1, a.feed([0, 0, 1, 1]).ack)
    }
    func testDamagedDataIsRefused() {
        XCTAssertNil(Rep.parse([0x0a, 50, 1])); XCTAssertNil(Rep.parse([0x08, 0xff])); XCTAssertNil(Rep.series(Rep.int(1, 113) + Rep.int(100, 1)))
        // Any bytes at all: it may refuse them, but never crash.
        for seed in 0..<3000 { var x = UInt64(seed) &* 6_364_136_223_846_793_005 &+ 1; let b = (0..<(seed % 60)).map { _ -> UInt8 in x = x &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407; return UInt8(x >> 56) }
            for m in [b, Rep.int(1, 113) + Rep.sub(9, Rep.sub(6, b)), Rep.int(1, 165) + Rep.sub(12, Rep.sub(4, b))] { _ = Rep.info(m); _ = Rep.battery(m); _ = Rep.liveBattery(m); _ = Rep.livePulse(m); _ = Rep.liveSteps(m); if let s = Rep.series(m) { _ = Rep.steps(s); _ = Rep.night(s) } } }
    }
    func testTheWholeConversation() async throws {
        let f = FakeBand(); f.day = day; let t = Talk(room: 20) { s, b in f.write(s, b) }; f.talk = t
        let i = try await t.ask(Rep.info(), .info); XCTAssertEqual("Example", i.flatMap(Rep.info)?.model)
        let b = try await t.ask(Rep.battery(), .battery); XCTAssertEqual(82, b.flatMap(Rep.battery)?.percent)
        let n = try await t.ask(Rep.series(day, Rep.sleep), .series); XCTAssertEqual(7.3, n.flatMap(Rep.series).flatMap(Rep.night)?.hours ?? 0, accuracy: 0.01)
        let s = try await t.ask(Rep.series(day, Rep.steps), .series); XCTAssertEqual(6_420, s.flatMap(Rep.series).map(Rep.steps))
        try await t.send(Rep.live(true)); let r = await t.messages.take(3); XCTAssertEqual(68, r.flatMap(Rep.livePulse))
        try await t.send(Rep.live(false)); t.close()
        XCTAssertEqual(hex(Rep.live(false)), f.asked.last.map(hex)); XCTAssertTrue(f.asked.allSatisfy { m in Rep.Command.allCases.contains { Int($0.rawValue) == Rep.type(m) } })
    }
    func testAClosedLinkEndsTheWait() async {
        let t = Talk(room: 100) { _, _ in }; Task { try? await Task.sleep(nanoseconds: 300_000_000); t.close() }
        let began = Date(); do { try await t.send(Rep.info()); XCTFail("nothing answered") } catch { XCTAssertTrue(error.localizedDescription.contains("disconnected")) }
        XCTAssertLessThan(Date().timeIntervalSince(began), 4)
    }
    func testTheExampleRunsAndStops() async {
        let b = Band(); b.start(example: true)
        for _ in 0..<100 where !b.done.contains(.pulse) { try? await Task.sleep(nanoseconds: 100_000_000) }
        XCTAssertEqual(Set(Step.allCases), b.done); XCTAssertEqual(82, b.battery?.percent); XCTAssertNil(b.trouble)
        b.stop(); for _ in 0..<100 where b.busy { try? await Task.sleep(nanoseconds: 100_000_000) }
        XCTAssertFalse(b.busy); XCTAssertFalse(b.report.contains("6,420") || b.report.contains("6420"))
    }
}
