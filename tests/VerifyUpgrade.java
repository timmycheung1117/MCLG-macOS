import java.nio.file.*;
import java.io.IOException;
import java.util.Arrays;

class VerifyUpgrade {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]), release = Path.of(args[1]);
        System.setProperty("user.home",dir.toAbsolutePath().toString());
        for (String file : new String[]{"latest.txt","notes.txt","MCLG.jar"})
            Files.copy(release.resolve(file), dir.resolve(file));
        var offer = Updates.check(dir.toUri());
        if (!Updates.newer(offer.version()) || !Updates.notes(offer).startsWith("MCLG " + offer.version() + "\n"))
            throw new AssertionError("Expected signed update and release notes");
        Path target = dir.resolve("installed.jar");
        Files.writeString(target, "previous");
        Updates.apply(offer, target);
        if (!Files.readString(dir.resolve("installed.jar.bak")).equals("previous") ||
            Files.mismatch(target, dir.resolve("MCLG.jar")) != -1) throw new AssertionError("Upgrade failed");
        Path original=dir.resolve("bundled.jar");
        Files.writeString(original,"sealed");
        System.setProperty("mclg.macBundle","true");
        try { Updates.apply(offer,original); } finally { System.clearProperty("mclg.macBundle"); }
        Path bundle=dir.resolve("Library/Application Support/MCLG/mac-updates").resolve(offer.version());
        if(!Files.readString(original).equals("sealed") ||
            Files.mismatch(bundle.resolve("MCLG.jar"),release.resolve("MCLG.jar"))!=-1 ||
            Files.mismatch(bundle.resolve("latest.txt"),release.resolve("latest.txt"))!=-1)
            throw new AssertionError("App update failed");
        Files.writeString(dir.resolve("MCLG.jar"), "truncated");
        try { Updates.apply(offer, target); throw new AssertionError("Damaged file accepted"); }
        catch (IOException expected) {}
        if (Files.mismatch(target, release.resolve("MCLG.jar")) != -1) throw new AssertionError("Changed after failure");
        Files.writeString(dir.resolve("latest.txt"), Files.readString(dir.resolve("latest.txt")).replaceFirst("^[0-9.]+", "90.0"));
        try { Updates.check(dir.toUri()); throw new AssertionError("Invalid signature accepted"); }
        catch (IOException expected) {}
        System.out.println("PASS signed JAR and Mac app upgrade, backup, invalid signature and corrupt JAR rejection");
    }
}
