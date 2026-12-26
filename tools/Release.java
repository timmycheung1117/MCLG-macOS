import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
class Release {
 public static void main(String[] args)throws Exception{
    Path dir=Path.of("../.private"), key=dir.resolve("release.key"), pub=Path.of("resources/release.pub");
    if(!Files.isRegularFile(pub)||!Files.isRegularFile(key))throw new IOException("Existing signing key pair required");
    if(args.length!=1)throw new IOException("Expected release version");
    String version=args[0];
    if(!version.matches("[0-9]{1,6}([.][0-9]{1,6}){1,2}"))throw new IOException("Invalid version");
    byte[] jar=Files.readAllBytes(Path.of("build/MCLG.jar"));
    String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar));
    String payload=version+"\n"+digest+"\n";
    var sig=Signature.getInstance("Ed25519");
    sig.initSign(KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(key))));
    sig.update(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    byte[] signed=sig.sign();
    sig.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Files.readAllBytes(pub))));
    sig.update(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    if(!sig.verify(signed))throw new IOException("wrong signing key");
    String notes=Files.readString(Path.of("resources/changes.txt"));
    if(!notes.startsWith("MCLG "+version+"\n")||notes.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>32000)throw new IOException("Check changes.txt");
    try(var jf=new java.util.jar.JarFile("build/MCLG.jar")){
        if(!notes.equals(new String(jf.getInputStream(jf.getJarEntry("changes.txt")).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)))throw new IOException("Rebuild JAR");
    }
    sig.initSign(KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(key))));
    sig.update(("MCLG notes\n"+payload+notes).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    Path parent=Files.createDirectories(Path.of("../releases/macOS"));
    Path output=parent.resolve(version);
    Path pending=dir.resolve("pending-site");
    if(Files.exists(pending))throw new IOException("Finish the pending release first");
    if(Files.exists(output) && !Files.readString(output.resolve("latest.txt")).startsWith(payload))
        throw new IOException("Existing release has a different digest");
    Path stage=Files.createTempDirectory(parent,"signed-");
    Files.writeString(stage.resolve("notes.txt"),Base64.getEncoder().encodeToString(sig.sign())+"\n"+notes);
    Files.write(stage.resolve("MCLG.jar"),jar);
    Files.writeString(stage.resolve("latest.txt"),payload+Base64.getEncoder().encodeToString(signed)+"\n");
    if(Files.exists(output)){
        // A disk image contains filesystem timestamps. Reuse it on retry.
        Files.copy(output.resolve("MCLG.dmg"),stage.resolve("MCLG.dmg"));
    }else if(new ProcessBuilder("bash","scripts/mac-dmg.sh",version,stage.toString(),stage.resolve("MCLG.dmg").toString())
            .inheritIO().start().waitFor()!=0)throw new IOException("Disk image verification failed");
    var sums = new ArrayList<String>();
    for(String name: List.of("MCLG.jar","latest.txt","notes.txt","MCLG.dmg")){
        var hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(stage.resolve(name)));
        sums.add("\""+name+"\":\""+HexFormat.of().formatHex(hash)+"\"");
    }
    Files.writeString(stage.resolve("manifest.json"),"{\"version\":\""+version+"\",\"files\":{"+String.join(",",sums)+"}}\n");
    if(!Files.exists(output))Files.move(stage,output,StandardCopyOption.ATOMIC_MOVE);
    else {
        if(Files.mismatch(stage.resolve("manifest.json"),output.resolve("manifest.json"))!=-1)
            throw new IOException("Existing release manifest conflict");
        for(String name: List.of("latest.txt","notes.txt","MCLG.jar","MCLG.dmg","manifest.json"))Files.delete(stage.resolve(name));
        Files.delete(stage);
    }
    if(new ProcessBuilder("python3","../MCLG-Website/scripts/build.py","--mac-version",version,
        "--archive",output.toAbsolutePath().resolve("MCLG-website.zip").toString())
        .inheritIO().start().waitFor()!=0)throw new IOException("Website build failed");
    var tmp=Files.createTempFile(dir,"release-",".tmp");
    Files.writeString(tmp,payload);
    Files.move(tmp,pending,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
 }
}
