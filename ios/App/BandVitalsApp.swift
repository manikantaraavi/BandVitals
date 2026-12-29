import SwiftUI

@main struct BandVitalsApp: App {
    @StateObject private var band = Band()
    @Environment(\.scenePhase) private var phase
    var body: some Scene { WindowGroup { Page(band: band)
        .onAppear { if ProcessInfo.processInfo.arguments.contains("-example") { band.start(example: true) } }
        .onChange(of: phase) { p in if p == .background { band.stop() } } } }
}

// MARK: The Dots look, as on Android
private func tone(_ dark: UInt32, _ light: UInt32) -> Color { Color(UIColor { t in let v = t.userInterfaceStyle == .dark ? dark : light
    return UIColor(red: CGFloat(v >> 16 & 0xff) / 255, green: CGFloat(v >> 8 & 0xff) / 255, blue: CGFloat(v & 0xff) / 255, alpha: 1) }) }
private let paper = tone(0x000000, 0xF1F1F1), card = tone(0x161616, 0xFFFFFF), rule = tone(0x333333, 0xD0D0D0), ink = tone(0xFFFFFF, 0x0A0A0A), soft = tone(0xCFCFCF, 0x3A3A3A), muted = tone(0xA3A3A3, 0x5E5E5E), red = tone(0xFF6B66, 0xB8141B)

private func font(_ family: String, _ size: CGFloat, _ axes: [Int: CGFloat]) -> Font {
    let d = UIFontDescriptor(fontAttributes: [.family: family, UIFontDescriptor.AttributeName(rawValue: kCTFontVariationAttribute as String): axes])
    return Font(UIFont(descriptor: d, size: size))
}
/// Weight and roundness of the variable fonts.
private func dots(_ size: CGFloat) -> Font { font("Doto", size, [0x77676874: 850, 0x524F4E44: 100]) }
private func plain(_ size: CGFloat, _ weight: CGFloat = 400) -> Font { font("Space Grotesk", UIFontMetrics.default.scaledValue(for: size), [0x77676874: weight]) }

private struct Lines: View {
    var body: some View { Canvas { g, s in
        let w = s.width, h = s.height
        func ribbon(_ k: Double, _ at: (Double, Double) -> CGPoint) { for i in 0..<26 { let q = Double(i) / 25; var p = Path()
            for n in 0...36 { let c = at(Double(n) / 36, q); if n == 0 { p.move(to: c) } else { p.addLine(to: c) } }
            g.stroke(p, with: .color(muted.opacity(k * (0.25 + 0.75 * (1 - q) * (1 - q)))), style: StrokeStyle(lineWidth: i % 5 == 0 ? 3.4 : 1.6, lineCap: .round)) } }
        ribbon(0.30) { t, q in CGPoint(x: w * (-0.1 + 1.2 * t), y: h * (0.33 - 0.29 * t + 0.035 * sin(t * 5 + q * 0.8) + q * 0.10 * (0.12 + t))) }
        ribbon(0.42) { t, q in CGPoint(x: w * (-0.1 + 1.2 * t), y: h * (0.60 + 0.11 * sin(t * 5.2 + q * 1.1) + q * 0.10 * (0.35 + t))) }
        ribbon(0.42) { t, q in CGPoint(x: w * (-0.1 + 1.2 * t), y: h * (0.86 - 0.10 * sin(t * 4.1 + 0.8 + q * 0.9) + q * 0.09 * (1.25 - t))) }
    }.accessibilityHidden(true) }
}

private struct Card<C: View>: View { @ViewBuilder let content: C
    var body: some View { VStack(alignment: .leading, spacing: 12) { content }.frame(maxWidth: .infinity, alignment: .leading).padding(20)
        .background(card.opacity(0.8), in: RoundedRectangle(cornerRadius: 28)).overlay(RoundedRectangle(cornerRadius: 28).stroke(rule.opacity(0.6))) } }

/// Dotted digits with a small plain unit.
private struct Figure: View { let name: String, value: String?, unit: String, note: String?
    var body: some View { VStack(alignment: .leading, spacing: 4) {
        Text(name).font(plain(16, 500)).foregroundColor(muted)
        HStack(alignment: .firstTextBaseline, spacing: 5) { Text(value ?? "–").font(dots(46)).foregroundColor(ink); if value != nil { Text(unit).font(plain(20, 500)).foregroundColor(ink) } }.lineLimit(1).minimumScaleFactor(0.6)
        if let note { Text(note).font(plain(14)).foregroundColor(muted) }
    }.frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine) } }

struct Page: View {
    @ObservedObject var band: Band
    @State private var copied = false
    private var picture: UIImage? { Bundle.main.path(forResource: "00", ofType: "webp").flatMap(UIImage.init(contentsOfFile:)) }
    private var slept: String? { band.night.map { let m = Int(($0.hours * 60).rounded()); return "\(m / 60):" + String(format: "%02d", m % 60) } }
    private var span: String? { band.night.map { let f = DateFormatter(); f.timeStyle = .short; f.dateStyle = .none; return "\(f.string(from: $0.start)) to \(f.string(from: $0.end))" } }

    var body: some View {
        ZStack { paper.ignoresSafeArea(); Lines().ignoresSafeArea()
            ScrollView { VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 2) { Text("BandVitals").font(dots(38)).foregroundColor(ink).accessibilityAddTraits(.isHeader); Text(band.example ? "iPhone test, example data" : "iPhone test").font(plain(16)).foregroundColor(band.example ? red : muted) }
                if let p = picture { Image(uiImage: p).resizable().scaledToFit().frame(height: 200).frame(maxWidth: .infinity).accessibilityHidden(true) }
                Card {
                    Text(band.words).font(plain(19, 500)).foregroundColor(ink)
                    if let t = band.trouble { Text(t).font(plain(16)).foregroundColor(red) }
                    Button { copied = false; band.busy ? band.stop() : band.start() } label: { Text(band.busy ? "Stop" : "Find my band").font(plain(17, 600)).foregroundColor(paper).padding(.horizontal, 26).frame(minHeight: 52).background(ink, in: Capsule()) }
                    if !band.busy { Button { copied = false; band.start(example: true) } label: { Text("No band? See an example").font(plain(16, 500)).underline().foregroundColor(ink).frame(minHeight: 44) } }
                }
                Card {
                    HStack(alignment: .top, spacing: 16) { Figure(name: "Heart rate", value: band.pulse.map(String.init), unit: "bpm", note: nil); Figure(name: "Battery", value: band.battery.map { "\($0.percent)" }, unit: "%", note: band.battery?.charge == 1 ? "Charging" : nil) }
                    HStack(alignment: .top, spacing: 16) { Figure(name: "Steps today", value: band.steps.map { $0.formatted() }, unit: "", note: nil); Figure(name: "Last night", value: slept, unit: "h", note: span) }
                }
                Card {
                    Text("What worked").font(plain(19, 600)).foregroundColor(ink)
                    ForEach(Step.allCases, id: \.self) { s in let ok = band.done.contains(s)
                        HStack { Text(s.rawValue).font(plain(16)).foregroundColor(ok ? ink : muted); Spacer(); Text(ok ? "Yes" : "Not yet").font(plain(16, 600)).foregroundColor(ok ? ink : muted) }.accessibilityElement(children: .combine) }
                    Button { UIPasteboard.general.string = band.report; copied = true } label: { Text(copied ? "Copied" : "Copy report").font(plain(17, 600)).foregroundColor(ink).padding(.horizontal, 26).frame(minHeight: 52).overlay(Capsule().stroke(muted)) }
                    Text("The report says what worked, and your iPhone and band versions. It has no health numbers. Nothing leaves your iPhone unless you send it.").font(plain(14)).foregroundColor(muted)
                }
            }.padding(16).frame(maxWidth: 640).frame(maxWidth: .infinity) }
        }
    }
}
