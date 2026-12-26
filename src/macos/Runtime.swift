import AppKit
import CryptoKit

// Pin both the archive and the publisher. Only install into per-user storage.
// Recheck the publisher before using a cached runtime.
enum Runtime25 {
    static let version = "25.0.5.1"
    #if arch(arm64)
    static let cpu = "aarch64"
    static let digest = "70adbb3ce5cf924c8b60dd84272fdd5fba6d021014aa0c1f5cf66a198bd270c5"
    static let bytes = 56303568
    #else
    static let cpu = "x64"
    static let digest = "fac7e81bba96b45cfc3381dbc8bbca6ffd129e3e30aed70493245b61dde7d639"
    static let bytes = 42215950
    #endif
    static let url = URL(string: "https://github.com/adoptium/temurin25-binaries/releases/download/jdk-\(version)%2B2/OpenJDK25U-jre_\(cpu)_mac_hotspot_\(version)_2.tar.gz")!
    static let fm = FileManager.default
    static let root = fm.homeDirectoryForCurrentUser.appendingPathComponent("Library/Application Support/MCLG/runtimes")
    static let folder = "temurin-\(version)+2-\(cpu)"

    static func run(_ tool: String, _ args: [String]) throws {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: tool)
        p.arguments = args
        try p.run()
        p.waitUntilExit()
        guard p.terminationStatus == 0 else { throw LaunchError.java }
    }

    static func verify(_ jre: URL) throws -> String {
        let java = jre.appendingPathComponent("Contents/Home/bin/java").path
        guard fm.isExecutableFile(atPath: java) else { throw LaunchError.java }
        let requirement = "anchor apple generic and certificate leaf[subject.OU] = \"JCDTMS22B4\""
        try run("/usr/bin/codesign", ["--verify", "--strict", "--deep", "-R=" + requirement, jre.path])
        return java
    }

    static func install(_ archive: URL, in directory: URL) throws -> String {
        let data = try Data(contentsOf: archive, options: .mappedIfSafe)
        guard data.count == bytes, SHA256.hash(data: data).map({String(format:"%02x",$0)}).joined() == digest
        else { throw LaunchError.java }
        try fm.createDirectory(at: directory, withIntermediateDirectories: true)
        let temp = directory.appendingPathComponent(UUID().uuidString)
        try fm.createDirectory(at: temp, withIntermediateDirectories: false)
        defer { try? fm.removeItem(at: temp) }
        try run("/usr/bin/tar", ["-xzf", archive.path, "-C", temp.path])
        let source = temp.appendingPathComponent("jdk-\(version)+2-jre")
        _ = try verify(source)
        let dest = directory.appendingPathComponent(folder)
        if fm.fileExists(atPath: dest.path) { return try verify(dest) }
        try fm.moveItem(at: source, to: dest)
        return try verify(dest)
    }

    static func prepare() throws -> String {
        let cached = root.appendingPathComponent(folder)
        if fm.fileExists(atPath: cached.path) { return try verify(cached) }
        NSApplication.shared.setActivationPolicy(.regular)
        NSApp.activate(ignoringOtherApps: true)
        let prompt = NSAlert()
        prompt.messageText = "首次启动需要 Java 25"
        prompt.informativeText = "未找到本机 Java 25。MCLG 可以从 Eclipse Adoptium 下载适合此 Mac 的 Temurin 运行时（约 \(bytes / 1000000) MB）。仅供 MCLG 使用，不会改变系统 Java。"
        prompt.addButton(withTitle: "下载并打开")
        prompt.addButton(withTitle: "取消")
        if prompt.runModal() != .alertFirstButtonReturn { exit(0) }

        let progress = NSAlert()
        progress.messageText = "正在下载 Java 25"
        progress.informativeText = "下载后将自动校验并打开 MCLG。"
        progress.addButton(withTitle: "取消")
        let bar = NSProgressIndicator(frame: NSRect(x: 0,y: 0,width: 300,height: 18))
        bar.isIndeterminate = false
        bar.maxValue = Double(bytes)
        progress.accessoryView = bar
        let task = URLSession.shared.downloadTask(with: url) { file, response, error in
            let result = Result<String,Error> {
                guard error == nil, (response as? HTTPURLResponse)?.statusCode == 200,
                      response?.url?.scheme == "https", let file else { throw LaunchError.java }
                return try install(file, in: root)
            }
            DispatchQueue.main.async {
                NSApp.stopModal(withCode: (try? result.get()) == nil ? .abort : .OK)
            }
        }
        let timer = Timer(timeInterval: 0.2, repeats: true) { _ in
            bar.doubleValue = Double(task.countOfBytesReceived)
            if task.countOfBytesReceived >= bytes { progress.messageText = "正在验证 Java 25" }
        }
        RunLoop.main.add(timer, forMode: .modalPanel)
        task.resume()
        let answer = progress.runModal()
        timer.invalidate()
        if answer == .alertFirstButtonReturn { task.cancel(); exit(0) }
        guard answer == .OK else { throw LaunchError.java }
        return try verify(cached)
    }
}
