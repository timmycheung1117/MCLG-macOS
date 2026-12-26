import com.google.gson.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;

class Library extends Catalog {
    record Mod(Path file,String title,String version,Icon icon){
        boolean enabled(){return file.getFileName().toString().endsWith(".jar");}
        boolean builtin(){return Set.of("mclg-local-look.jar","mclg-local-look.jar.disabled").contains(file.getFileName().toString());}
        void trash()throws IOException{
            if(!file.getParent().equals(game.resolve("mods"))||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
                ||!file.getFileName().toString().matches(".+\\.jar(\\.disabled)?"))throw new IOException("模组已更改，请刷新列表");
            Path marker=game.resolve("looks/removed");
            boolean added=builtin()&&!Files.exists(marker);
            if(added)Files.createFile(marker);
            try{
                var desktop=Desktop.getDesktop();
                if(!desktop.isSupported(Desktop.Action.MOVE_TO_TRASH)||!desktop.moveToTrash(file.toFile()))
                    throw new IOException("macOS 无法将这个文件移到废纸篓，请检查目录权限。");
            }catch(Exception e){if(added)Files.deleteIfExists(marker);throw e;}
        }
        Path toggle()throws IOException{
            String n=file.getFileName().toString();
            var target=file.resolveSibling(enabled()?n+".disabled":n.substring(0,n.length()-9));
            if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))throw new IOException("已存在同名文件，未做更改");
            return Files.move(file,target);
        }
    }
    static List<Path> modPaths()throws IOException{
        try(var files=Files.list(Files.createDirectories(game.resolve("mods")))){
            return files.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)&&p.getFileName().toString().matches(".+\\.jar(\\.disabled)?"))
                .sorted().toList();
        }
    }
    static List<Mod> mods()throws IOException{
        return modPaths().stream().map(Library::readMod).toList();
    }
    static Mod readMod(Path file){
        String title=file.getFileName().toString(),version="未识别的模组";
        Icon icon=null;
        if(Loaders.external(mc)){
            try(var z=new ZipFile(file.toFile())){
                var info=forgeInfo(z);title=info[1];version=info[2];
                var e=z.getEntry(info[3]);if(e!=null)try(var input=z.getInputStream(e)){icon=decode(input.readNBytes(4194304));}
            }catch(Exception ignored){}
            return new Mod(file,title,version,icon);
        }
        try(var zip=new ZipFile(file.toFile());var in=zip.getInputStream(zip.getEntry("fabric.mod.json"))){
            var m=JsonParser.parseString(new String(in.readNBytes(512*1024),UTF_8)).getAsJsonObject();
            title=s(m,m.has("name")?"name":"id");version=s(m,"version");
            if(m.has("icon")){
                var value=m.get("icon");
                if(value.isJsonObject())value=value.getAsJsonObject().entrySet().stream()
                    .min(Comparator.comparingInt(e->Math.abs(Integer.parseInt(e.getKey())-96))).orElseThrow().getValue();
                try(var image=zip.getInputStream(zip.getEntry(value.getAsString()))){icon=decode(image.readNBytes(4194304));}
            }else if("mclg_look".equals(s(m,"id")))icon=new ImageIcon(Landscape.logo().getScaledInstance(42,42,Image.SCALE_SMOOTH));
        }catch(Exception ignored){}
        return new Mod(file,title,version,icon);
    }
    static final Map<String,Icon> icons=new ConcurrentHashMap<>();
    static final Set<String> pending=ConcurrentHashMap.newKeySet();
    static final ExecutorService images=Executors.newFixedThreadPool(5,r->{var t=new Thread(r);t.setDaemon(true);return t;});
    static Icon decode(byte[] bytes)throws Exception{
        try(var data=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))){
            var readers=ImageIO.getImageReaders(data);
            if(!readers.hasNext())return null;
            var reader=readers.next();
            try{
                reader.setInput(data);
                if(reader.getWidth(0)>4096||reader.getHeight(0)>4096)return null;
                var img=reader.read(0);
                var result=new BufferedImage(88,88,BufferedImage.TYPE_INT_ARGB);
                var g=result.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(img,0,0,88,88,null);g.dispose();
                return new ImageIcon(result){
                    public int getIconWidth(){return 44;}
                    public int getIconHeight(){return 44;}
                    public void paintIcon(Component c,Graphics g,int x,int y){g.drawImage(result,x,y,44,44,null);}
                };
            }finally{reader.dispose();}
        }
    }
    static Icon fetchIcon(String url)throws Exception{
        if(url.isBlank()||!"cdn.modrinth.com".equals(URI.create(url).getHost())||!url.startsWith("https://"))return null;
        var dir=Files.createDirectories(cache.resolve("icons"));
        var path=dir.resolve(UUID.nameUUIDFromBytes(url.getBytes(UTF_8))+".img");
        if(Files.exists(path))return decode(Files.readAllBytes(path));
        byte[] bytes;
        try(var in=get(url).body()){bytes=in.readNBytes(4194305);}
        if(bytes.length>4194304)return null;
        var icon=decode(bytes);
        if(icon==null){
            var src=Files.createTempFile(dir,"image",".webp");
            var png=Files.createTempFile(dir,"image",".png");
            try{
                Files.write(src,bytes);
                var task=new ProcessBuilder("/usr/bin/sips","-Z","96","-s","format","png",src.toString(),"--out",png.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                if(!task.waitFor(10,TimeUnit.SECONDS)){task.destroyForcibly();return null;}
                if(task.exitValue()!=0)return null;
                bytes=Files.readAllBytes(png);icon=decode(bytes);
            }finally{Files.deleteIfExists(src);Files.deleteIfExists(png);}
        }
        if(icon!=null)Files.write(path,bytes);
        return icon;
    }
    static void loadIcon(Hit h,JComponent list){
        if(h.icon().isBlank()||icons.containsKey(h.icon())||!pending.add(h.icon()))return;
        images.submit(()->{
            try{
                var icon=fetchIcon(h.icon());
                if(icon!=null){icons.put(h.icon(),icon);SwingUtilities.invokeLater(list::repaint);}
            }catch(Exception ignored){}finally{pending.remove(h.icon());}
        });
    }
}
