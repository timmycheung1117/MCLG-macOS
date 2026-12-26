// swiftc src/macos/Runtime.swift tests/macos/main.swift -o build/verify-runtime
// Pass a matching official Temurin archive as the only argument.
import Foundation
enum LaunchError: Error { case java }
let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: false)
defer { try? FileManager.default.removeItem(at: dir) }
let corrupt = dir.appendingPathComponent("corrupt.tar.gz")
try Data("corrupt".utf8).write(to: corrupt)
do {
    _ = try Runtime25.install(corrupt, in: dir)
    fatalError("Invalid archive accepted")
} catch LaunchError.java {}
let archive = URL(fileURLWithPath: CommandLine.arguments[1])
let java = try Runtime25.install(archive, in: dir)
let cached = try Runtime25.verify(dir.appendingPathComponent(Runtime25.folder))
precondition(java == cached)
try Runtime25.run(java, ["-version"])
print("PASS temporary install, publisher, cache and tamper rejection")
