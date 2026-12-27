import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// scripts/test.sh runs this class with a separate home, public key and two file sources.
class VerifyUpdateFallback {
    static final String VERSION = "99.0.1";
    final KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    final byte[] jar = Files.readAllBytes(Path.of("build/MCLG.jar"));
    final Path dir, primary, mirror, custom, target, cache, installed, backup, marker;

    VerifyUpdateFallback() throws Exception {
        dir = Path.of(System.getProperty("user.home"));
        require(dir.equals(Path.of(Updates.class.getProtectionDomain().getCodeSource().getLocation().toURI())),
                "Test must use isolated classes");
        primary = Files.createDirectory(dir.resolve("OFFICIAL"));
        mirror = Files.createDirectory(dir.resolve("MIRROR"));
        custom = Files.createDirectory(dir.resolve("custom"));
        target = Files.writeString(dir.resolve("启动器 MCLG 2.jar"), "previous");
        cache = dir.resolve("Library/Application Support/MCLG/jar-updates");
        installed = cache.resolve(VERSION).resolve("MCLG.jar");
        backup = installed.resolveSibling("MCLG.jar.bak");
        marker = installed.resolveSibling("latest.txt");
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
        publish(site, VERSION, bytes);
    }
    void publish(Path site, String version, byte[] bytes) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String payload = version + "\n" + hash + "\n";
        String notes = "MCLG " + version + "\n" + site.getFileName() + "\n";
        Files.writeString(site.resolve("latest.txt"), payload + sign(payload) + "\n");
        Files.writeString(site.resolve("notes.txt"), sign("MCLG notes\n" + payload + notes) + "\n" + notes);
        Files.write(site.resolve("MCLG.jar"), bytes);
    }
    byte[] snapshot(Path file) throws IOException {
        return Files.exists(file) ? Files.readAllBytes(file) : null;
    }
    void reject(VerifyDownloads.Action action) throws Exception {
        byte[] before = snapshot(target), oldBackup = snapshot(backup);
        byte[] oldJar = snapshot(installed), oldMarker = snapshot(marker);
        try {
            action.run();
            throw new AssertionError("Unexpected update success");
        } catch (IOException expected) {}
        require(Arrays.equals(before, snapshot(target)), "Failed update changed launcher");
        require(Arrays.equals(oldBackup, snapshot(backup)) && Arrays.equals(oldJar, snapshot(installed)) &&
                Arrays.equals(oldMarker, snapshot(marker)), "Failed update changed installed files");
    }
    void checkSelection() throws Exception {
        // The newest *usable* version wins, including across a decimal boundary.
        Path previous = Files.createDirectory(cache.resolve("99.0.9"));
        publish(previous, "99.0.9", jar);
        Path previousJar = previous.resolve("MCLG.jar");
        publish(custom, "99.0.10", jar);
        var next = Updates.check(custom.toUri());
        Updates.apply(next, previousJar);
        Path latest = cache.resolve(next.version()).resolve("MCLG.jar");
        Path manifest = latest.resolveSibling("latest.txt");
        require(latest.equals(Updates.installed()) && Files.mismatch(latest.resolveSibling("MCLG.jar.bak"), previousJar) == -1,
                "Chained update did not select and back up the running version");
        Files.writeString(latest, "corrupt");
        require(previousJar.equals(Updates.installed()), "Damaged cache did not fall back");
        Updates.apply(next, previousJar);
        require(latest.equals(Updates.installed()), "Did not repair damaged JAR");
        String valid = Files.readString(manifest);
        Files.writeString(manifest, valid.replace(Files.readAllLines(manifest).get(2), sign("other")));
        require(previousJar.equals(Updates.installed()), "Untrusted cache signature was accepted");
        Updates.apply(next, previousJar);
        require(latest.equals(Updates.installed()) && valid.equals(Files.readString(manifest)), "Did not repair bad signature");
        Files.delete(manifest);
        require(previousJar.equals(Updates.installed()), "Incomplete update was selected");
        Files.writeString(manifest, valid);
        require(latest.equals(Updates.installed()), "Repaired cache remained unavailable");
        System.setProperty("mclg.macBundle", "true");
        try { require(Updates.installed() == null, "Mac app picked up standalone JAR updates"); }
        finally { System.clearProperty("mclg.macBundle"); }
    }
    // Actually start an offline, test-signed child JVM. A path lookup alone
    // wouldn't detect lost arguments, a wrong home directory or a launch loop.
    void checkLaunch() throws Exception {
        Path fixture=Files.createDirectory(dir.resolve("fixture"));
        Path source=Files.writeString(fixture.resolve("MCLG.java"),"""
            import java.nio.file.*;
            class MCLG {
                public static void main(String[] args) throws Exception {
                    if(!Boolean.getBoolean("mclg.loadedUpdate")) throw new AssertionError();
                    Files.writeString(Path.of(System.getProperty("user.home"),"started"),args[0]);
                }
            }
            """);
        require(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,source.toString())==0,
                "Failed to build launch fixture");
        Manifest manifest=new Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version","1.0");
        manifest.getMainAttributes().putValue("Main-Class","MCLG");
        var bytes=new java.io.ByteArrayOutputStream();
        try(var out=new JarOutputStream(bytes,manifest)){
            out.putNextEntry(new JarEntry("MCLG.class"));
            Files.copy(fixture.resolve("MCLG.class"),out);
        }
        publish(custom,"101.0.1",bytes.toByteArray());
        Updates.apply(Updates.check(custom.toUri()),target);
        var expected="中文 MCLG 2.jar";
        require(Updates.startInstalled(new String[]{expected}),"No update launched");
        Path result=dir.resolve("started");
        for(int i=0;i<200 && (!Files.exists(result)||Files.size(result)==0);i++) Thread.sleep(50);
        require(expected.equals(Files.readString(result)),"Updated child process did not start");
    }
    void run() throws Exception {
        require(Updates.installed() == null, "Expected no installed update");
        Files.createDirectories(cache);
        publish(Files.createDirectory(cache.resolve("0.0.1")), "0.0.1", jar);
        publish(Files.createDirectory(cache.resolve(Updates.VERSION)), Updates.VERSION, jar);
        publish(Files.createDirectory(cache.resolve("100.0.1")), "100.0.0", jar);
        publish(Files.createDirectory(cache.resolve("100.0.2")), "100.0.2", "not a JAR".getBytes(UTF_8));
        require(Updates.installed() == null, "Old, mismatched or malformed JAR selected");
        Object fileKey = Files.getAttribute(target, "basic:fileKey");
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
        require(installed.equals(Updates.installed()) && Arrays.equals(jar, Files.readAllBytes(installed)) &&
                Files.readString(backup).equals("previous") && Files.mismatch(marker, mirror.resolve("latest.txt")) == -1,
                "Queued fallback and backup");

        // A valid but different build of the same version must never replace the confirmed offer.
        byte[] other = Arrays.copyOf(jar, jar.length + 1);
        publish(primary, other);
        reject(() -> Updates.apply(offer, target));
        reject(() -> Updates.applyQueued("", false, VERSION, offer.digest(), target));
        var conflicting = Updates.check(primary.toUri());
        reject(() -> Updates.apply(conflicting, target));
        Path retry = Files.writeString(dir.resolve("other.jar"), "before mirror job");
        Updates.applyQueued("", restored.mirrorFirst(), restored.version(), restored.digest(), retry);
        require(Arrays.equals(jar, Files.readAllBytes(installed)) && Files.readString(backup).equals("previous"),
                "Mirror-selected queue lost its source or replaced the first backup");

        publish(primary, jar);
        Files.writeString(primary.resolve("MCLG.jar"), "truncated");
        Files.writeString(installed, "damaged cache");
        require(Updates.installed() == null, "Damaged cache was selected");
        DownloadProgress.reset(true);
        Updates.apply(offer, target);
        require(!DownloadProgress.snapshot().active() && DownloadProgress.snapshot().done() == jar.length,
                "Retry must not double-count bytes");
        DownloadProgress.reset(false);
        require(Arrays.equals(jar, Files.readAllBytes(installed)) && Files.readString(backup).equals("previous"),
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
        checkSelection();
        checkLaunch();
        require(fileKey != null && fileKey.equals(Files.getAttribute(target, "basic:fileKey")) &&
                Files.readString(target).equals("previous") && !Files.exists(target.resolveSibling(target.getFileName()+".bak")),
                "Original double-click entry changed");
        System.out.println("PASS stable entry, source fallback, queue, cache verification, recovery and app isolation");
    }
    public static void main(String[] args) throws Exception { new VerifyUpdateFallback().run(); }
}
