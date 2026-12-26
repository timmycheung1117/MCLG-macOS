import AppKit
import CryptoKit
import Foundation

struct Release {
    let version: String
    let jar: URL
}
enum LaunchError: Error { case invalid, java, start }

func verified(_ directory: URL, _ key: Curve25519.Signing.PublicKey) throws -> Release {
    let lines = try String(contentsOf: directory.appendingPathComponent("latest.txt"), encoding: .utf8)
        .split(separator: "\n", omittingEmptySubsequences: true).map(String.init)
    guard lines.count == 3,
          lines[0].range(of: #"^[0-9]{1,6}(\.[0-9]{1,6}){1,2}$"#, options: .regularExpression) != nil,
          let signature = Data(base64Encoded: lines[2]),
          key.isValidSignature(signature, for: Data((lines[0] + "\n" + lines[1] + "\n").utf8))
    else { throw LaunchError.invalid }
    let jar = directory.appendingPathComponent("MCLG.jar")
    let digest = SHA256.hash(data: try Data(contentsOf: jar)).map { String(format: "%02x", $0) }.joined()
    guard digest == lines[1] else { throw LaunchError.invalid }
    return Release(version: lines[0], jar: jar)
}

func javaPath() throws -> String {
    let p = Process()
    p.executableURL = URL(fileURLWithPath: "/usr/libexec/java_home")
    p.arguments = ["-F", "-v", "25"]
    let output = Pipe()
    p.standardOutput = output
    try p.run()
    p.waitUntilExit()
    let dir = String(decoding: output.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
        .trimmingCharacters(in: .whitespacesAndNewlines)
    guard p.terminationStatus == 0, !dir.isEmpty else { throw LaunchError.java }
    return dir + "/bin/java"
}

let checking = CommandLine.arguments.contains("--verify")
do {
    guard let resources = Bundle.main.resourceURL else { throw LaunchError.invalid }
    let der = try Data(contentsOf: resources.appendingPathComponent("release.pub"))
    guard der.count == 44 else { throw LaunchError.invalid }
    let key = try Curve25519.Signing.PublicKey(rawRepresentation: der.suffix(32))
    var selected = try verified(resources, key)
    let updates = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Library/Application Support/MCLG/mac-updates")
    for folder in (try? FileManager.default.contentsOfDirectory(at: updates, includingPropertiesForKeys: nil)) ?? [] {
        if let newer = try? verified(folder, key), newer.version == folder.lastPathComponent,
           newer.version.compare(selected.version, options: .numeric) == .orderedDescending {
            selected = newer
        }
    }
    let java: String
    if let installed = try? javaPath() {
        java = installed
    } else if checking {
        java = try Runtime25.verify(Runtime25.root.appendingPathComponent(Runtime25.folder))
    } else {
        do { java = try Runtime25.prepare() } catch { throw LaunchError.java }
    }
    if checking { print("Verified MCLG " + selected.version + " and Java 25"); exit(0) }
    let args = [java, "-Xdock:name=MCLG", "-Dmclg.macBundle=true", "-jar", selected.jar.path]
    var argv = args.map { strdup($0) } + [nil]
    execv(java, &argv)
    throw LaunchError.start
} catch {
    if checking { fputs("Application verification failed\n", stderr); exit(1) }
    let alert = NSAlert()
    alert.messageText = "无法打开 MCLG"
    alert.informativeText = (error as? LaunchError) == .java ? "Java 25 下载或校验失败。请检查网络后重试，或自行安装 JDK 25 后再打开 MCLG。" : "启动文件或签名验证失败，请重新安装 MCLG。"
    alert.runModal()
    exit(1)
}
