import java.awt.Desktop;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.zip.ZipFile;
import javax.swing.Icon;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

class Management extends Library {
    static void moveToTrash(Path target)throws IOException{
        var desktop=Desktop.getDesktop();
        if(!desktop.isSupported(Desktop.Action.MOVE_TO_TRASH)||!desktop.moveToTrash(target.toFile()))
            throw new IOException("无法移到废纸篓，请检查文件权限。");
    }
    static void checkFolder(Path parent,Path child)throws IOException{
        if(!child.startsWith(parent))throw new IOException("目录不匹配");
        for(Path name:parent.relativize(child)){
            parent=parent.resolve(name);
            if(Files.isSymbolicLink(parent))throw new IOException("不操作链接目录，请检查 "+parent);
        }
    }
    static Path location(Path instance,int kind,boolean enabled){
        if(kind!=1&&kind!=2)throw new IllegalArgumentException();
        return (enabled?instance:instance.resolve(".mclg-disabled")).resolve(dirs[kind]);
    }
    static boolean packFile(Path file,int kind){
        if(Files.isRegularFile(file,NOFOLLOW_LINKS))return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip");
        return Files.isDirectory(file,NOFOLLOW_LINKS)&&(kind==1?Files.isDirectory(file.resolve("shaders"),NOFOLLOW_LINKS):
            Files.isRegularFile(file.resolve("pack.mcmeta"),NOFOLLOW_LINKS));
    }
    record Pack(Path file,int kind,boolean enabled,Object key,long size,boolean folder,Icon icon){
        String title(){return file.getFileName().toString();}
        void verify()throws IOException{
            Path parent=location(game,kind,enabled);
            checkFolder(root,parent);
            if(!parent.equals(file.getParent())||!packFile(file,kind)||
               !Objects.equals(key,Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS).fileKey()))
                throw new IOException("文件已变化，请刷新后重试");
        }
        void flip()throws IOException{
            verify();
            Path dir=location(game,kind,!enabled);
            checkFolder(root,dir);
            Path dst=Files.createDirectories(dir).resolve(file.getFileName());
            if(Files.exists(dst,NOFOLLOW_LINKS))throw new IOException("目标已有同名文件，未覆盖。");
            Files.move(file,dst);
        }
        void trash()throws IOException{verify();moveToTrash(file);}
    }
    static Icon packIcon(Path file,boolean folder){
        try{
            if(folder){
                Path icon=file.resolve("pack.png");
                if(Files.isRegularFile(icon,NOFOLLOW_LINKS)&&Files.size(icon)<=4194304)return decode(Files.readAllBytes(icon));
            }else try(var zip=new ZipFile(file.toFile())){
                var entry=zip.getEntry("pack.png");
                if(entry!=null&&entry.getSize()<=4194304)try(var in=zip.getInputStream(entry)){return decode(in.readNBytes(4194304));}
            }
        }catch(Exception ignored){}
        return null;
    }
    static List<Pack> packs(Path instance,int kind)throws IOException{
        var result=new ArrayList<Pack>();
        for(boolean enabled:new boolean[]{true,false}){
            Path folder=location(instance,kind,enabled);
            checkFolder(instance.getParent(),folder);
            if(!Files.isDirectory(folder))continue;
            try(var files=Files.list(folder)){
                for(Path f:files.sorted().toList()){
                    if(f.getFileName().toString().startsWith(".")||!packFile(f,kind))continue;
                    var attrs=Files.readAttributes(f,BasicFileAttributes.class,NOFOLLOW_LINKS);
                    result.add(new Pack(f,kind,enabled,attrs.fileKey(),attrs.size(),attrs.isDirectory(),packIcon(f,attrs.isDirectory())));
                }
            }
        }
        return result;
    }
    static void ensureStopped(String id)throws IOException{
        Path marker=Versions.directory(id).resolve("running.pid");
        if(!Files.isRegularFile(marker,NOFOLLOW_LINKS))return;
        try{
            long pid=Long.parseLong(Files.readString(marker).strip());
            if(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false))
                throw new IOException("请先退出 Minecraft "+id+" 再管理文件");
        }catch(NumberFormatException ignored){}
    }
    static void uninstall(String id,boolean includeGame)throws IOException{
        if(!Versions.installed(id))throw new IOException("版本列表已变化，请刷新");
        ensureStopped(id);
        var dir=Versions.directory(id);
        if(Files.isSymbolicLink(dir)||Files.isSymbolicLink(home))throw new IOException("不删除链接目录");
        var client=cache.resolve(id.equals("26.1")?"client.jar":"clients/"+id+".jar");
        checkFolder(home,client.getParent());
        Path data=dir.resolve("game");
        checkFolder(dir,data);
        var files=new ArrayList<Path>();
        files.add(client);
        if(Loaders.external(id))files.add(dir.resolve("loader"));
        if(!id.equals("26.1"))files.add(dir.resolve("installed.json"));
        files.add(dir.resolve("mac-window.jar"));
        if(includeGame)files.add(data);
        else{
            checkFolder(dir,data.resolve(".fabric"));
            files.add(data.resolve(".fabric/remappedJars"));
        }
        // Only stage this installation, never its parent or the shared assets and settings.
        var staged=new LinkedHashMap<Path,Path>();
        Path bundle=Files.createTempDirectory(home,"MCLG-"+id+"-");
        try{
            for(Path f:files){
                if(!Files.exists(f,NOFOLLOW_LINKS))continue;
                if(Files.isSymbolicLink(f))throw new IOException("不删除链接文件 "+f);
                Path dest=bundle.resolve(f.getFileName());
                Files.move(f,dest);staged.put(f,dest);
            }
            moveToTrash(bundle);
        }catch(Exception failure){
            for(var entry:staged.entrySet())try{Files.move(entry.getValue(),entry.getKey());}
                catch(IOException restore){failure.addSuppressed(restore);}
            try{Files.deleteIfExists(bundle);}catch(IOException ex){throw new IOException("未能还原全部文件，保留在 "+bundle,failure);}
            throw failure;
        }
    }
}
