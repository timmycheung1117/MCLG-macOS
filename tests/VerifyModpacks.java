import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// Install an offline synthetic pack twice alongside an existing, same-version Fabric instance.
class VerifyModpacks {
    static String hash(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes));
    }
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void entry(ZipOutputStream out,String path,String text)throws IOException{
        out.putNextEntry(new ZipEntry(path));out.write(text.getBytes(UTF_8));out.closeEntry();
    }
    static Path sample(String override)throws Exception{
        var rows=new JsonArray();
        for(String name:List.of("mods/a.jar","mods/server.jar","shaderpacks/b.zip","resourcepacks/c.zip")){
            byte[] payload=name.getBytes(UTF_8);
            String digest=hash(payload);
            Files.write(Files.createDirectories(Engine.cache.resolve("downloads")).resolve(digest),payload);
            String env=name.contains("server")?"unsupported":name.contains("b.zip")?"optional":"required";
            rows.add(new Gson().toJsonTree(Map.of("path",name,"hashes",Map.of("sha512",digest),
                "env",Map.of("client",env),"downloads",List.of("https://cdn.modrinth.com/fixture/"+name))));
        }
        var data=Map.of("formatVersion",1,"game","minecraft","name","Test","versionId","v1","files",rows,
            "dependencies",Map.of("minecraft","26.1","fabric-loader","0.18.5"));
        Path zip=Files.createTempFile(Engine.home,"test",".mrpack");
        try(var out=new ZipOutputStream(Files.newOutputStream(zip))){
            entry(out,"modrinth.index.json",new Gson().toJson(data));
            entry(out,"overrides/"+override,"original");
            entry(out,"client-overrides/config/settings","client");
            entry(out,"server-overrides/config/settings","server");
        }
        return zip;
    }
    static void test()throws Exception{
        Files.writeString(Files.createDirectories(Engine.cache).resolve("client.jar"),"original");
        Versions.select("26.1");
        Path original=Files.writeString(Files.createDirectories(Engine.game.resolve("saves")).resolve("world"),"keep");
        var path=sample("config/settings");
        var plan=Modpacks.parse(path,hash(Files.readAllBytes(path)));
        check(plan.kind().equals("fabric")&&plan.loader().equals("0.18.5"));
        check(plan.parts().size()==3&&plan.count("mods")==1&&plan.count("shaderpacks")==1&&plan.count("resourcepacks")==1);
        var metadata=Engine.metadata("game");
        var client=VerifySpeed.put("clients/packs/26.1.jar","pack-client".getBytes(UTF_8));
        var asset=VerifySpeed.put("fixture","asset".getBytes(UTF_8));
        String h=Engine.s(asset,"sha1");
        VerifySpeed.put("assets/objects/"+h.substring(0,2)+"/"+h,"asset".getBytes(UTF_8));
        var index=VerifySpeed.put("assets/indexes/pack.json",("{\"objects\":{\"sample\":{\"hash\":\""+h+"\"}}}").getBytes(UTF_8));
        index.addProperty("id","pack");
        metadata.add("assetIndex",index);
        metadata.getAsJsonObject("downloads").add("client",client);
        metadata.add("libraries",new JsonArray());
        Modpacks.Installer fake=id->new Versions.Profile(id,plan.loader(),metadata,Loaders.empty(metadata));
        var one=Modpacks.install(plan,s->{},fake);
        Versions.select(one.id());
        var launch=Engine.prepare(s->{});
        check(launch.equals(Engine.prepare(s->{}))&&launch.contains(Engine.cache.resolve(one.client()).toString()));
        Path first=Files.writeString(Engine.game.resolve("mods/a.jar"),"personal");
        var two=Modpacks.install(plan,s->{},fake);
        check(Engine.mc.equals(one.id())&&!one.dir().equals(two.dir())&&Versions.local().size()==3);
        check(Modpacks.caption(one.id()).equals("Test")&&Modpacks.caption(two.id()).equals("Test"));
        check(Loaders.display(one.id()).startsWith("Test · ")&&!Loaders.display(one.id()).equals(Loaders.display(two.id())));
        check(new Modpacks.Info("  星球物语  ","1").title().equals("星球物语"));
        Versions.select(two.id());
        check(Loaders.version(Engine.mc).equals("26.1")&&Loaders.type(Engine.mc).equals("fabric"));
        for(String name:List.of("mods/a.jar","shaderpacks/b.zip","resourcepacks/c.zip"))
            check(Files.readString(Engine.game.resolve(name)).equals(name));
        check(!Files.exists(Engine.game.resolve("mods/server.jar")));
        check(Files.readString(Engine.game.resolve("config/settings")).equals("client"));
        check(Files.readString(first).equals("personal")&&Files.readString(original).equals("keep"));
        check(!two.client().equals(Versions.read("26.1").client()));
        for(String type:Loaders.TYPES){
            String id=Loaders.key("1.20.1",type)+"+abcdef12";
            check(Loaders.type(id).equals(type)&&Loaders.version(id).equals("1.20.1"));
            Versions.directory(id);
        }
        try{Modpacks.install(plan,s->{},id->{throw new IOException("abort");});throw new AssertionError();}
        catch(IOException expected){check(expected.getMessage().equals("abort"));}
        try(var list=Files.list(Engine.base)){check(list.count()==2);}
        for(String bad:List.of("../escape","/absolute","C:/other","dir/../file","mods\\bad.jar","looks/skin.png")){
            try{Modpacks.parse(sample(bad),"");throw new AssertionError(bad);}catch(IOException expected){}
        }
        try{Modpacks.source("https://invalid.example/data",false);throw new AssertionError();}catch(IOException expected){}
        Files.writeString(path,"changed");
        try{Modpacks.install(plan,s->{},fake);throw new AssertionError();}catch(IOException expected){}
        check(Versions.local().size()==3);
        System.out.println("PASS duplicate modpacks, isolation, pinned loader, client files, overrides, paths and rollback");
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("mclg-pack");
        System.setProperty("mclg.dir",dir.toString());System.setProperty("user.home",dir.toString());
        try{test();}finally{Loaders.cleanup(dir);}
    }
}
