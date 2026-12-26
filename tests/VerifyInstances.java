import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.List;

// Run in an empty, temporary instance root. No game downloads or user data.
class VerifyInstances {
    public static void main(String[] args)throws Exception{
        var test=Files.createTempDirectory("mclg-instances");
        System.setProperty("mclg.dir",test.toString());
        try{verify();}finally{
            try(var paths=Files.walk(test)){
                for(var path:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }
    static void reject(Versions.Release r,String kind,String message)throws Exception{
        try{
            Loaders.install(r,kind,"",s->{throw new AssertionError("Unexpected download");});
            throw new AssertionError("Duplicate accepted");
        }catch(IOException e){if(!e.getMessage().contains(message))throw e;}
    }
    static void verify()throws Exception{
        var r=new Versions.Release("26.1","","","");
        var folders=List.of("mods","resourcepacks","shaderpacks","saves","config");
        for(String type:Loaders.TYPES){
            var id=Loaders.key(r.id(),type);
            var dir=Versions.directory(id);
            if(Versions.installed(id))throw new AssertionError(id);
            Files.createDirectories(dir);
            try(var channel=FileChannel.open(dir.resolve(".install.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                var lock=channel.lock()){
                reject(r,type,"正在安装");
            }
            var v=Engine.metadata("game");
            if(type.equals("fabric"))Files.createFile(Files.createDirectories(Engine.cache).resolve("client.jar"));
            else Versions.write(dir.resolve("installed.json"),new Versions.Profile(id,"test",v,Loaders.empty(v)));
            Versions.select(id);
            for(String folder:folders)Files.writeString(Files.createDirectories(Engine.game.resolve(folder)).resolve("probe"),id,StandardOpenOption.CREATE_NEW);
            reject(r,type,"已安装");
        }
        if(Versions.local().size()!=4)throw new AssertionError();
        for(String id:Versions.local()){
            Versions.select(id);
            for(String folder:folders)if(!Files.readString(Engine.game.resolve(folder+"/probe")).equals(id))throw new AssertionError(id);
            System.out.println("PASS "+id);
        }
    }
}
