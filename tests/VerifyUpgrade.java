import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.io.IOException;
import static java.nio.charset.StandardCharsets.UTF_8;

class VerifyUpgrade {
    static void require(boolean ok, String reason) { if (!ok) throw new AssertionError(reason); }
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]).toAbsolutePath(), release = Path.of(args[1]);
        System.setProperty("user.home",dir.toString());
        for (String file : new String[]{"latest.txt","notes.txt","MCLG.jar"})
            Files.copy(release.resolve(file), dir.resolve(file));
        var offer = Updates.check(dir.toUri());
        if (!Updates.newer(offer.version()) || !Updates.notes(offer).startsWith("MCLG " + offer.version() + "\n"))
            throw new AssertionError("Expected signed update and release notes");
        Path support = dir.resolve("Library/Application Support/MCLG");
        Path bundle = support.resolve("mac-updates").resolve(offer.version());
        Path cache = support.resolve("jar-updates").resolve(offer.version());
        Path installed = cache.resolve("MCLG.jar");
        require(Updates.installed() == null, "Expected an empty cache");
        Path original = Files.writeString(dir.resolve("bundled.jar"), "sealed");
        System.setProperty("mclg.macBundle","true");
        try { Updates.apply(offer,original); } finally { System.clearProperty("mclg.macBundle"); }
        require(Files.readString(original).equals("sealed") &&
                Files.mismatch(bundle.resolve("MCLG.jar"), release.resolve("MCLG.jar")) == -1 &&
                Files.mismatch(bundle.resolve("latest.txt"), release.resolve("latest.txt")) == -1,
                "App update failed");
        require(Updates.installed() == null, "JAR launcher selected an app update");

        Path folder = Files.createDirectory(dir.resolve("我的 启动器"));
        Path target = Files.writeString(folder.resolve("MCLG 2.jar"), "previous");
        var before = Files.readAttributes(target, BasicFileAttributes.class);
        Files.writeString(dir.resolve("MCLG.jar"), "truncated");
        try { Updates.apply(offer, target); throw new AssertionError("Damaged file accepted"); }
        catch (IOException expected) {}
        require(Updates.installed() == null && Files.readString(target).equals("previous"), "Changed after failure");
        Files.copy(release.resolve("MCLG.jar"), dir.resolve("MCLG.jar"), StandardCopyOption.REPLACE_EXISTING);
        try (var stream = Files.newInputStream(target)) {
            Updates.apply(offer, target);
            require(new String(stream.readAllBytes(), UTF_8).equals("previous"), "Open JAR changed under the running JVM");
        }
        var after = Files.readAttributes(target, BasicFileAttributes.class);
        require(before.fileKey() != null && before.fileKey().equals(after.fileKey()) &&
                before.lastModifiedTime().equals(after.lastModifiedTime()) && Files.readString(target).equals("previous"),
                "Finder's original JAR was replaced or rewritten");
        require(!Files.exists(folder.resolve("MCLG 2.jar.bak")), "Backup beside the launcher");
        require(installed.equals(Updates.installed()) && Files.mismatch(installed, release.resolve("MCLG.jar")) == -1 &&
                Files.mismatch(cache.resolve("latest.txt"), release.resolve("latest.txt")) == -1 &&
                Files.readString(cache.resolve("MCLG.jar.bak")).equals("previous"), "Signed update or backup missing");
        require(Files.readString(bundle.resolve("MCLG.jar.bak")).equals("sealed"), "JAR update overwrote app backup");
        Files.writeString(dir.resolve("latest.txt"), Files.readString(dir.resolve("latest.txt")).replaceFirst("^[0-9.]+", "90.0"));
        try { Updates.check(dir.toUri()); throw new AssertionError("Invalid signature accepted"); }
        catch (IOException expected) {}
        System.out.println("PASS stable Finder JAR, signed update, separate app backup and damaged download rejection");
    }
}
