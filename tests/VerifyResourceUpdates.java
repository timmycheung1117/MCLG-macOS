import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import com.google.gson.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// Run against temporary game data. No network, player data or executable mods.
class VerifyResourceUpdates {
    static void require(boolean value,String text){if(!value)throw new AssertionError(text);}
    static class Fixture extends VerifyDownloads.Fixtures implements ResourceUpdates.Index {
        final Map<String,JsonObject> current=new HashMap<>(),latest=new HashMap<>();
        final Map<String,Integer> kinds=new HashMap<>();
        int expected;
        public JsonObject lookup(List<String> hashes,int kind,boolean updates){
            require(kind==expected,"wrong category");
            require(!hashes.isEmpty()&&hashes.size()<=50,"batch size");
            var rows=new JsonObject();
            for(var h:hashes){
                require(kinds.getOrDefault(h,kind)==kind,"mixed categories");
                var result=(updates?latest:current).get(h);
                if(result!=null)rows.add(h,result);
            }
            return rows;
        }
        Path previous(String key,int k,boolean enabled,boolean sameName,JsonObject... deps)throws Exception{
            var next=add(key,k,deps);
            String filename=key+(sameName?"":"-v0")+(k==0?".jar":".zip");
            var folder=k==0?game.resolve("mods"):Management.location(game,k,enabled);
            var original=Files.createDirectories(folder).resolve(filename+(k==0&&!enabled?".disabled":""));
            try(var out=new ZipOutputStream(Files.newOutputStream(original))){
                out.putNextEntry(new ZipEntry(new String[]{"fabric.mod.json","shaders/old","pack.mcmeta"}[k]));
                out.write(("{\"id\":\""+key+"\",\"version\":\"0\"}").getBytes(UTF_8));
            }
            String h=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(Files.readAllBytes(original)));
            var old=next.deepCopy();
            old.addProperty("id",key+"0");old.addProperty("version_number","0.9");
            old.addProperty("date_published","2025-12-01T00:00:00Z");
            old.getAsJsonArray("files").get(0).getAsJsonObject().getAsJsonObject("hashes").addProperty("sha512",h);
            current.put(h,old);latest.put(h,next);kinds.put(h,k);
            return original;
        }
        ResourceUpdates.Scan scan(int k)throws Exception{
            expected=k;return ResourceUpdates.check(k,this,s->{});
        }
        void run()throws Exception{
            Versions.select("26.1");
            require(scan(0).checked()==0,"empty");
            add("common",0);
            var off=previous("sleep",0,false,false,need("common"));
            var on=previous("awake",0,true,true,need("common"));
            var shader=previous("rays",1,true,false);
            var disabled=previous("fog",1,false,true);
            var pack=previous("colors",2,true,false);
            var other=previous("stones",2,false,false);
            var folder=Files.createDirectories(game.resolve("resourcepacks/folder"));
            Files.writeString(folder.resolve("pack.mcmeta"),"{}");
            Files.writeString(game.resolve("mods/mclg-local-look.jar"),"built-in");
            Files.writeString(game.resolve("mods/unknown.jar"),"not indexed");
            var mods=scan(0);
            require(mods.checked()==3&&mods.offers().size()==2&&mods.skipped().size()==1,"skip builtin or unknown");
            require(Files.exists(off)&&Files.notExists(game.resolve("mods/common.jar")),"scan must not install");
            var snapshot=Files.readAllBytes(on);
            Files.writeString(on,"changed");
            VerifyDownloads.expect(()->ResourceUpdates.install(mods,mods.offers(),s->{}),"改变");
            Files.write(on,snapshot);
            require(ResourceUpdates.install(mods,mods.offers(),s->{})==3,"merge shared dependency");
            require(Files.exists(game.resolve("mods/sleep.jar.disabled"))&&!Files.exists(off)&&Files.exists(on)
                &&Files.exists(game.resolve("mods/common.jar"))&&Files.exists(shader)&&Files.exists(pack),"mod state and scope");
            var settings=Files.createDirectories(game.resolve("config")).resolve("iris.properties");
            Files.writeString(settings,"# test\r\nshaderPack=rays-v0.zip\r\nfoo=true\r\n");
            var both=scan(1);require(both.checked()==2&&both.offers().size()==2,"shader count");
            var oldDisabled=Files.readAllBytes(disabled);
            ResourceUpdates.install(both,both.offers(),s->{});
            require(!Files.exists(shader)&&Files.exists(game.resolve("shaderpacks/rays.zip"))&&Files.exists(disabled)
                &&!Arrays.equals(Files.readAllBytes(disabled),oldDisabled),"disabled shader with same name");
            require(Files.readString(settings).equals("# test\r\nshaderPack=rays.zip\r\nfoo=true\r\n"),"shader preferences");
            var config=game.resolve("options.txt");
            Files.writeString(config,"other:colors-v0.zip\nresourcePacks:[\"vanilla\",\"file/colors-v0.zip\"]\n");
            var packs=scan(2);
            require(packs.offers().size()==2&&packs.skipped().size()==1,"folder skipped");
            ResourceUpdates.install(packs,List.of(packs.offers().get(0)),s->{});
            require(Files.readString(config).equals("other:colors-v0.zip\nresourcePacks:[\"vanilla\",\"file/colors.zip\"]\n")
                &&Files.exists(other)&&Files.notExists(pack),"selected only and active reference");
            var next=scan(2);
            var dest=other.resolveSibling("stones.zip");
            Files.writeString(dest,"unrelated");
            VerifyDownloads.expect(()->ResourceUpdates.install(next,next.offers(),s->{}),"同名");
            require(Files.readString(dest).equals("unrelated")&&Files.exists(other),"collision protected");
            Files.delete(dest);
            var oldId=mc;
            mc="26.1-forge";
            try{VerifyDownloads.expect(()->ResourceUpdates.install(next,next.offers(),s->{}),"实例");}
            finally{mc=oldId;}
            ResourceUpdates.install(next,next.offers(),s->{});
            require(Files.exists(dest)&&!Files.exists(other)&&Files.notExists(game.resolve("resourcepacks/stones.zip")),"disabled pack");
            previous("beta",1,true,false);versions.get("beta1").addProperty("version_type","beta");
            previous("older",1,true,false);versions.get("older1").addProperty("date_published","2024-01-01T00:00:00Z");
            previous("incompatible",1,true,false);versions.get("incompatible1").getAsJsonArray("game_versions").set(0,new JsonPrimitive("1.20.1"));
            require(scan(1).offers().isEmpty(),"no preview, downgrade or incompatible version");
            var a=previous("before",1,true,false);
            var z=previous("zzlast",1,true,false);
            var conflict=scan(1);var saved=Files.readAllBytes(a);
            var end=game.resolve("shaderpacks/zzlast.zip");
            VerifyDownloads.expect(()->ResourceUpdates.install(conflict,conflict.offers(),msg->{
                if(msg.startsWith("正在备份"))try{Files.writeString(end,"external");}catch(Exception e){throw new RuntimeException(e);}
            }),"zzlast.zip");
            require(Arrays.equals(Files.readAllBytes(a),saved)&&Files.exists(z)&&Files.readString(end).equals("external")
                &&Files.notExists(a.resolveSibling("before.zip")),"rollback on late conflict");
            try(var all=Files.walk(root.resolve("resource-backups"))){
                require(all.anyMatch(f->f.endsWith("mods/sleep-v0.jar.disabled")),"retained backup");
            }
            System.out.println("PASS scope, idle, selection, activation, new dependencies, same filename, backups, config, stale detection, conflicts, rollback");
        }
    }
    static void allMods()throws Exception{
        var fixture=new Fixture();
        Versions.select("26.1");
        Path saved=Engine.game;
        Engine.game=Files.createDirectories(saved.resolve("full-inventory"));
        try{
            var lib=fixture.previous("baseLib",0,false,false);
            var child=fixture.previous("child",0,true,false,Fixture.need("baseLib"));
            var parentHash=Engine.scanHash(child);
            fixture.latest.put(parentHash,fixture.current.get(parentHash));
            var libHash=Engine.scanHash(lib);
            for(int i=0;i<118;i++){
                var item=fixture.previous("extra"+i,0,true,false,Fixture.need("baseLib"));
                String sha=Engine.scanHash(item);
                fixture.latest.put(sha,fixture.current.get(sha));
            }
            // An installed dependency remains a separate update even if its parent is current.
            var result=fixture.scan(0);
            require(result.checked()==120&&result.details().size()==120&&result.skipped().isEmpty(),"multi-batch coverage");
            require(result.offers().size()==1&&result.offers().get(0).main().old().path().equals(lib)
                    &&!result.offers().get(0).main().enable(),"standalone disabled dependency");
            fixture.latest.remove(libHash);
            require(fixture.scan(0).offers().size()==1,"missing batch item recovered from history");
            var original=Files.readAllBytes(child);
            var stamp=Files.getLastModifiedTime(child);original[0]^=1;
            Files.write(child,original);Files.setLastModifiedTime(child,stamp);
            require(!Engine.scanHash(child).equals(parentHash),"stale content fingerprint");
            var broken=new ResourceUpdates.Index(){
                public JsonObject lookup(List<String> hashes,int kind,boolean latest)throws IOException{
                    if(hashes.contains(libHash)&&latest)throw new IOException("one failed batch");
                    return fixture.lookup(hashes,kind,latest);
                }
                public JsonElement load(String path)throws Exception{return fixture.load(path);}
            };
            var partial=ResourceUpdates.check(0,broken,x->{});
            require(partial.checked()==120&&partial.details().size()+partial.skipped().size()==120
                &&partial.details().size()>=69&&partial.skipped().stream().anyMatch(x->x.contains("baseLib")&&x.contains("查询失败")),
                "failed batch reported, others complete");
            Path component=Engine.game.resolve("component.jar");
            Engine.ensureComponent(component,original);
            Files.setLastModifiedTime(component,stamp);
            Engine.ensureComponent(component,original);
            require(stamp.equals(Files.getLastModifiedTime(component)),"unchanged component rewritten");
            Files.writeString(component,"damaged");Engine.ensureComponent(component,original);
            require(Arrays.equals(Files.readAllBytes(component),original),"component repair");
            System.out.println("PASS all 120 mods, independent dependencies, fallback, partial failure and component reuse");
        }finally{Engine.game=saved;}
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("mclg-updates");
        System.setProperty("mclg.dir",dir.toString());
        try{new Fixture().run();allMods();}
        finally{try(var walk=Files.walk(dir)){for(Path f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
