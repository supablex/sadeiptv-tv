// Renders the launcher icon + Android TV banner from the macOS app icon.
// Usage: swift tools/make-icons.swift <AppIcon.icns> <res dir>
import AppKit

let args = CommandLine.arguments
guard args.count == 3, let icon = NSImage(contentsOfFile: args[1]) else { fatalError("usage: make-icons.swift AppIcon.icns resDir") }
let res = URL(fileURLWithPath: args[2])

func png(_ width: Int, _ height: Int, to path: String, draw: (NSRect) -> Void) {
    let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: width, pixelsHigh: height, bitsPerSample: 8,
                               samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB,
                               bytesPerRow: 0, bitsPerPixel: 0)!
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
    draw(NSRect(x: 0, y: 0, width: width, height: height))
    NSGraphicsContext.restoreGraphicsState()
    let url = res.appendingPathComponent(path)
    try! FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    try! rep.representation(using: .png, properties: [:])!.write(to: url)
}

for (dir, size) in [("mipmap-mdpi", 48), ("mipmap-hdpi", 72), ("mipmap-xhdpi", 96), ("mipmap-xxhdpi", 144), ("mipmap-xxxhdpi", 192)] {
    png(size, size, to: "\(dir)/ic_launcher.png") { icon.draw(in: $0) }
}

png(640, 360, to: "drawable-xhdpi/banner.png") { r in
    NSGradient(starting: NSColor(calibratedRed: 0.07, green: 0.09, blue: 0.10, alpha: 1),
               ending: NSColor(calibratedRed: 0.06, green: 0.33, blue: 0.28, alpha: 1))!.draw(in: r, angle: 0)
    icon.draw(in: NSRect(x: 44, y: 80, width: 200, height: 200))
    let style = NSMutableParagraphStyle(); style.alignment = .left
    let title: [NSAttributedString.Key: Any] = [.font: NSFont.systemFont(ofSize: 64, weight: .bold),
                                                 .foregroundColor: NSColor.white, .paragraphStyle: style]
    let sub: [NSAttributedString.Key: Any] = [.font: NSFont.systemFont(ofSize: 26, weight: .medium),
                                               .foregroundColor: NSColor(white: 0.8, alpha: 1), .paragraphStyle: style]
    NSAttributedString(string: "Sade", attributes: title).draw(at: NSPoint(x: 270, y: 180))
    NSAttributedString(string: "IPTV", attributes: title).draw(at: NSPoint(x: 270, y: 108))
    NSAttributedString(string: "Canlı TV", attributes: sub).draw(at: NSPoint(x: 272, y: 72))
}
print("icons written")
