import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.*;

// One process per active job keeps the existing instance-relative loader,
// resource and rollback code isolated from the desktop's current selection.
final class DownloadWorker extends Engine {
    private static volatile String status="正在准备";
    private static final CountDownLatch permit=new CountDownLatch(1);
    private static volatile boolean running,committing,stopped,launcher;
    private static FileChannel installLock;
    private static void send(String type,String text,double speed){
        var p=DownloadProgress.snapshot();
        long total=p.active()?p.total():p.done();
        var event=new DownloadQueue.Event(type,text,p.done(),total,speed);
        System.out.println("MCLG "+DownloadQueue.JSON.toJson(event));
        System.out.flush();
    }
    static void commit()throws Exception{
        if(!running||committing)return;
        // Only the final filesystem mutation is exclusive, not the downloads.
        installLock=FileChannel.open(home.resolve(".download-install.lock"),CREATE,WRITE,LinkOption.NOFOLLOW_LINKS);
        installLock.lock();
        if(stopped)throw new InterruptedException();
        send("commit","",0);
        permit.await();
        if(stopped)throw new InterruptedException();
        committing=true;
    }
    private static void meter(){
        long last=0,tick=System.nanoTime();double average=0;
        try{
            while(!committing){
                Thread.sleep(350);
                long now=System.nanoTime(),bytes=launcher?DownloadProgress.snapshot().done():Transfers.bytes();
                double speed=(bytes-last)*1e9/Math.max(1,now-tick);
                average=average==0?speed:.65*average+.35*speed;
                last=bytes;tick=now;
                send("progress",DownloadProgress.snapshot().active()&&!Transfers.activity.isBlank()?Transfers.activity:status,average);
            }
        }catch(InterruptedException ignored){}
    }
    private static void controls(BufferedReader in,Thread owner){
        try{
            String line=in.readLine();
            if("commit".equals(line)){permit.countDown();return;}
        }catch(IOException ignored){}
        stopped=true;Transfers.pause(true);owner.interrupt();
    }
    private static void select(String id)throws Exception{
        if(!Versions.installed(id))throw new IOException("目标实例已移除，请重新选择");
        Versions.select(id);
        Management.ensureStopped(id);
    }
    private static void execute(DownloadQueue.Request r,String bin)throws Exception{
        String id=r.instance();
        switch(r.kind()){
            case FILES->{select(id);Catalog.batch(r.files(),s->status=s);}
            case UPDATES->{
                select(id);
                for(var offer:r.updates())for(var c:offer.files()){
                    c.file().validate();
                    if(c.old()!=null){
                        var path=c.old().path();
                        int kind=c.file().kind();
                        Path dir=kind==0?game.resolve("mods"):Management.location(game,kind,c.old().enabled());
                        if(!path.equals(dir.resolve(path.getFileName()))||!path.normalize().equals(path))
                            throw new IOException("原资源路径不属于此实例");
                    }
                }
                var scan=new ResourceUpdates.Scan(id,game,0,0,r.updates(),List.of(),List.of());
                ResourceUpdates.install(scan,r.updates(),s->status=s);
            }
            case MANIFEST->Modpacks.inspect(r.pack());
            case PACK->{
                var pack=Modpacks.inspect(r.pack());
                if(!id.startsWith(pack.baseId()+"+"))throw new IOException("整合包版本不匹配");
                if(Versions.installed(id)){
                    if(!pack.info().equals(Modpacks.info(id)))throw new IOException("整合包实例冲突");
                    return;
                }
                Modpacks.install(pack,s->status=s,key->Loaders.installNew(Modpacks.release(pack.version()),
                        pack.kind(),bin,s->status=s,key,pack.loader()),id);
            }
            case VERSION->{
                if(!id.equals(Loaders.key(r.version().id(),Loaders.type(id))))throw new IOException("游戏版本不匹配");
                if(Versions.installed(id)){select(id);prepare(active,s->status=s);}
                else Loaders.install(r.version(),Loaders.type(id),bin,s->status=s);
            }
            case LAUNCHER->{
                launcher=true;
                var prefs=new Properties();
                Path config=home.resolve("launcher.properties");
                if(Files.isRegularFile(config))try(var input=Files.newInputStream(config)){prefs.load(input);}
                var offer=Updates.check(Updates.source(prefs.getProperty("updateOverride","")));
                if(!offer.version().equals(r.upgrade().version())||!offer.digest().equals(r.upgrade().digest()))
                    throw new IOException("更新版本已变化，请重新检查");
                if(Updates.newer(offer.version()))Updates.apply(offer,Updates.current());
            }
            case REPAIR->{select(id);prepare(active,s->status=s);}
        }
    }
    public static void main(String[] args){
        int code=1;
        try{
            var in=new BufferedReader(new InputStreamReader(System.in,UTF_8));
            var request=DownloadQueue.JSON.fromJson(in.readLine(),DownloadQueue.Request.class);
            DownloadSources.select(Integer.parseInt(args[1]));
            DownloadProgress.reset(true);running=true;
            var owner=Thread.currentThread();
            var control=new Thread(()->controls(in,owner));control.setDaemon(true);control.start();
            var ticker=new Thread(DownloadWorker::meter);ticker.setDaemon(true);ticker.start();
            execute(request,args[0]);
            if(!stopped){send("done","",0);code=0;}
        }catch(Throwable e){
            while(e instanceof ExecutionException&&e.getCause()!=null)e=e.getCause();
            if(!stopped)send("error",Objects.toString(e.getMessage(),e.getClass().getSimpleName()),0);
        }finally{
            if(installLock!=null)try{installLock.close();}catch(IOException ignored){}
            System.exit(code);
        }
    }
}
