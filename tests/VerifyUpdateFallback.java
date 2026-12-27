import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// scripts/test.sh runs this class with a separate home, public key and two file sources.
class VerifyUpdateFallback {
    static final String VERSION = "99.0.1";
    final KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    final byte[] jar = Files.readAllBytes(Path.of("build/MCLG.jar"));
    final Path dir, primary, mirror, custom, target, backup;

    VerifyUpdateFallback() throws Exception {
        dir = Path.of(System.getProperty("user.home"));
        require(dir.equals(Path.of(Updates.class.getProtectionDomain().getCodeSource().getLocation().toURI())),
                "Test must use isolated classes");
        primary = Files.createDirectory(dir.resolve("OFFICIAL"));
        mirror = Files.createDirectory(dir.resolve("MIRROR"));
        custom = Files.createDirectory(dir.resolve("custom"));
        target = Files.writeString(dir.resolve("installed.jar"), "previous");
        backup = dir.resolve("installed.jar.bak");
        Files.write(dir.resolve("release.pub"), keys.getPublic().getEncoded(), StandardOpenOption.CREATE_NEW);
        require(Updates.OFFICIAL.equals(primary.toUri()) && Updates.MIRROR.equals(mirror.toUri()),
                "Refusing to contact live sites");
    }
    static void require(boolean ok, String reason) { if (!ok) throw new AssertionError(reason); }
    String sign(String text) throws Exception {
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(keys.getPrivate());
        sig.update(text.getBytes(UTF_8));
        return Base64.getEncoder().encodeToString(sig.sign());
    }
    void publish(Path site, byte[] bytes) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String payload = VERSION + "\n" + hash + "\n";
        String notes = "MCLG " + VERSION + "\n" + site.getFileName() + "\n";
        Files.writeString(site.resolve("latest.txt"), payload + sign(payload) + "\n");
        Files.writeString(site.resolve("notes.txt"), sign("MCLG notes\n" + payload + notes) + "\n" + notes);
        Files.write(site.resolve("MCLG.jar"), bytes);
    }
    void reject(VerifyDownloads.Action action) throws Exception {
        byte[] before = Files.readAllBytes(target);
        byte[] oldBackup = Files.exists(backup) ? Files.readAllBytes(backup) : null;
        try {
            action.run();
            throw new AssertionError("Unexpected update success");
        } catch (IOException expected) {}
        require(Arrays.equals(before, Files.readAllBytes(target)), "Failed update changed launcher");
        require(oldBackup == null ? !Files.exists(backup) : Arrays.equals(oldBackup, Files.readAllBytes(backup)),
                "Failed update changed backup");
    }
    void run() throws Exception {
        publish(primary, jar);
        publish(mirror, jar);
        var offer = Updates.checkUpdate("");
        require(offer.source().equals(primary.toUri()) && Updates.notes(offer).endsWith("OFFICIAL"), "Official first");
        Files.delete(primary.resolve("notes.txt"));
        require(Updates.notes(offer).endsWith("MIRROR"), "Signed notes fallback");

        Path metadata = primary.resolve("latest.txt");
        Files.writeString(metadata, Files.readString(metadata).replace(VERSION, "99.0.2"));
        reject(() -> Updates.check(Updates.OFFICIAL));
        var trusted = Updates.checkUpdate("");
        require(trusted.source().equals(mirror.toUri()) && trusted.version().equals(VERSION) &&
                trusted.digest().equals(offer.digest()), "Rejected signature must use verified mirror metadata");
        Files.delete(metadata);
        reject(() -> Updates.check(Updates.OFFICIAL)); // Release verification must remain single-site.
        var alternate = Updates.checkUpdate("");
        require(alternate.source().equals(mirror.toUri()), "Missing official manifest");
        String queued = DownloadQueue.JSON.toJson(DownloadQueue.Request.launcher(alternate));
        var restored = DownloadQueue.JSON.fromJson(queued, DownloadQueue.Request.class).upgrade();
        require(restored.mirrorFirst(), "Queued task lost preferred mirror");
        var legacy = com.google.gson.JsonParser.parseString(queued).getAsJsonObject();
        legacy.getAsJsonObject("upgrade").remove("mirrorFirst");
        var oldJob = DownloadQueue.JSON.fromJson(legacy, DownloadQueue.Request.class).upgrade();
        require(!oldJob.mirrorFirst(), "Legacy jobs start with the official site");
        Updates.applyQueued("", oldJob.mirrorFirst(), oldJob.version(), oldJob.digest(), target);
        require(Arrays.equals(jar, Files.readAllBytes(target)) && Files.readString(backup).equals("previous"),
                "Queued fallback and backup");

        // A valid but different build of the same version must never replace the confirmed offer.
        byte[] other = Arrays.copyOf(jar, jar.length + 1);
        publish(primary, other);
        reject(() -> Updates.apply(offer, target));
        reject(() -> Updates.applyQueued("", false, VERSION, offer.digest(), target));
        Files.writeString(target, "before mirror job");
        Updates.applyQueued("", restored.mirrorFirst(), restored.version(), restored.digest(), target);
        require(Arrays.equals(jar, Files.readAllBytes(target)), "Mirror-selected queue lost its source");

        publish(primary, jar);
        Files.writeString(primary.resolve("MCLG.jar"), "truncated");
        Files.writeString(target, "before retry");
        DownloadProgress.reset(true);
        Updates.apply(offer, target);
        require(!DownloadProgress.snapshot().active() && DownloadProgress.snapshot().done() == jar.length,
                "Retry must not double-count bytes");
        DownloadProgress.reset(false);
        require(Arrays.equals(jar, Files.readAllBytes(target)) && Files.readString(backup).equals("before retry"),
                "Corrupt primary JAR did not switch");
        Files.writeString(mirror.resolve("MCLG.jar"), "also damaged");
        reject(() -> Updates.apply(offer, target));
        publish(mirror, other);
        reject(() -> Updates.apply(offer, target));
        publish(mirror, jar);
        Files.delete(primary.resolve("MCLG.jar"));
        System.setProperty("mclg.macBundle", "true");
        try { Updates.apply(offer, target); } finally { System.clearProperty("mclg.macBundle"); }
        var bundle = dir.resolve("Library/Application Support/MCLG/mac-updates").resolve(VERSION);
        require(Arrays.equals(jar, Files.readAllBytes(bundle.resolve("MCLG.jar"))) &&
                Files.mismatch(bundle.resolve("latest.txt"), mirror.resolve("latest.txt")) == -1,
                "Bundle fallback lost signed manifest");

        reject(() -> Updates.checkUpdate(custom.toString()));
        publish(custom, jar);
        var manual = Updates.checkUpdate(custom.toString());
        require(manual.source().equals(custom.toUri()), "Custom source ignored");
        Files.delete(custom.resolve("MCLG.jar"));
        reject(() -> Updates.apply(manual, target));
        reject(() -> Updates.applyQueued(custom.toString(), true, VERSION, offer.digest(), target));

        for (Path site : List.of(primary, mirror)) {
            var manifest = site.resolve("latest.txt");
            Files.writeString(manifest, Files.readString(manifest).replace(VERSION, "99.0.2"));
        }
        reject(() -> Updates.checkUpdate(""));
        System.out.println("PASS signed launcher source priority, fallback, queue, bundle, conflicts and custom isolation");
    }
    public static void main(String[] args) throws Exception { new VerifyUpdateFallback().run(); }
}
