import com.google.gson.*;
import com.google.gson.stream.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// The desktop owns the journal and task state. Each worker has its own
// instance selection, network counters and download pools.
final class DownloadQueue {
    enum Kind { FILES, MANIFEST, PACK, VERSION, UPDATES, REPAIR, LAUNCHER }
    enum State {
        WAITING("排队中"), RUNNING("下载中"), PAUSED("已暂停"), CONFIRM("待确认"),
        INSTALLING("安装中"), DONE("已完成"), CANCELLED("已取消"), FAILED("失败");
        final String label;
        State(String label){this.label=label;}
        boolean finished(){return this==DONE||this==CANCELLED;}
    }
    record Upgrade(String version,String digest,boolean mirrorFirst){}
    record Request(Kind kind,String name,String instance,List<Catalog.Download> files,
                   Versions.Release version,Catalog.ReleaseFile pack,List<ResourceUpdates.Offer> updates,Upgrade upgrade){
        static Request files(String instance,List<Catalog.Download> files){
            var main=files.get(0);
            return new Request(Kind.FILES,main.name()+(files.size()>1?" 等 "+files.size()+" 个文件":""),instance,List.copyOf(files),null,null,null,null);
        }
        static Request manifest(Catalog.ReleaseFile pack){
            return new Request(Kind.MANIFEST,"整合包 · "+Engine.s(Modpacks.archive(pack.data()),"filename"),"",null,null,pack,null,null);
        }
        Request confirmed(Modpacks.Plan plan){
            return packRequest(plan.info().title(),plan.baseId());
        }
        Request packRequest(String title,String base){
            return new Request(Kind.PACK,title,base+"+"+UUID.randomUUID().toString().substring(0,8),null,null,pack,null,null);
        }
        static Request version(Versions.Release release,String id){
            return new Request(Kind.VERSION,"Minecraft "+Loaders.display(id),id,null,release,null,null,null);
        }
        static Request repair(String id){
            return new Request(Kind.REPAIR,"补全 Minecraft 游戏文件",id,null,null,null,null,null);
        }
        static Request updates(String id,String name,List<ResourceUpdates.Offer> offers){
            return new Request(Kind.UPDATES,name+"更新 · "+offers.size()+" 项",id,null,null,null,List.copyOf(offers),null);
        }
        static Request launcher(Updates.Offer offer){
            return new Request(Kind.LAUNCHER,"MCLG "+offer.version(),"",null,null,null,null,
                new Upgrade(offer.version(),offer.digest(),offer.automatic()&&Updates.MIRROR.equals(offer.source())));
        }
        long size(){
            if(kind==Kind.MANIFEST)return pack.size(3);
            if(kind!=Kind.FILES||files.stream().anyMatch(f->f.size()<0))return -1;
            return files.stream().mapToLong(Catalog.Download::size).sum();
        }
    }
    static final Gson JSON=new GsonBuilder().registerTypeHierarchyAdapter(Path.class,new TypeAdapter<Path>(){
        public void write(JsonWriter writer,Path path)throws IOException{writer.value(path.toString());}
        public Path read(JsonReader reader)throws IOException{return Path.of(reader.nextString());}
    }.nullSafe()).create();
    record Event(String type,String text,long done,long total,double speed){}
    static final class Job {
        String id=UUID.randomUUID().toString();
        volatile Request request;
        volatile State state=State.WAITING;
        volatile long done,total;
        volatile String note="";
        transient volatile double speed;
        transient volatile Process process;
        transient boolean started,stop;
        Job(Request request){this.request=request;total=request.size();}
        String progress(){
            if(state==State.DONE)return "100%";
            if(total<=0)return "—";
            return Math.min(99,(int)(100.0*done/total))+"%";
        }
        String eta(){
            if(state!=State.RUNNING)return state.label;
            if(total<0||speed<=0)return "估算中";
            if(done>=total)return "校验中";
            return "约 "+DownloadProgress.duration((long)Math.ceil((total-done)/speed));
        }
        String size(){
            if(state==State.DONE&&total>0)return DownloadProgress.format(total);
            return DownloadProgress.format(done)+" / "+DownloadProgress.format(total);
        }
    }
    private final Path journal;
    private final Supplier<String> runtime;
    private final Consumer<Job> changed;
    private final Consumer<String> warning;
    private final List<Job> jobs=new ArrayList<>();
    private final ExecutorService pool=Executors.newFixedThreadPool(3,r->{
        Thread t=new Thread(r,"MCLG queue");t.setDaemon(true);return t;
    });
    private boolean closing;
    private int running;
    private long lastSaved;
    DownloadQueue(Path path,Supplier<String> runtime,Consumer<Job> changed,Consumer<String> warning){
        this.journal=path;this.runtime=runtime;this.changed=changed;this.warning=warning;
    }
    synchronized List<Job> list(){return List.copyOf(jobs);}
    synchronized boolean pending(String id){
        return jobs.stream().anyMatch(j->j.request.instance.equals(id)&&
            (j.started||j.state==State.WAITING||j.state==State.PAUSED));
    }
    synchronized void restore()throws IOException{
        if(!Files.exists(journal))return;
        try{
            Job[] saved=JSON.fromJson(Files.readString(journal),Job[].class);
            for(Job job:saved){
                UUID.fromString(job.id);
                if(job.request.kind==null||job.request.name==null||job.request.instance==null||job.state==null)
                    throw new IOException("下载记录不完整");
                if(job.request.kind==Kind.PACK&&!Versions.INSTANCE.matcher(job.request.instance).matches())
                    throw new IOException("整合包实例编号无效");
                if(job.state==State.RUNNING||job.state==State.INSTALLING)job.state=State.WAITING;
            }
            jobs.addAll(Arrays.asList(saved));
        }catch(Exception bad){
            Files.move(journal,journal.resolveSibling("queue-invalid-"+UUID.randomUUID()+".json"));
            throw new IOException("下载记录无法读取，已保留原文件",bad);
        }
        schedule();
    }
    private void save(){
        try{
            Files.createDirectories(journal.getParent());
            Path tmp=Files.createTempFile(journal.getParent(),"queue-",".tmp");
            try{
                Files.writeString(tmp,JSON.toJson(jobs),UTF_8);
                Files.move(tmp,journal,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(tmp);}
            lastSaved=System.nanoTime();
        }catch(IOException|JsonIOException ex){warning.accept("下载队列保存失败 · "+ex.getMessage());}
    }
    synchronized Job add(Request request){
        if(closing)throw new IllegalStateException("正在退出启动器");
        for(Job j:jobs)if(!j.state.finished()&&j.request.equals(request))return j;
        var j=new Job(request);jobs.add(0,j);save();schedule();return j;
    }
    synchronized void confirm(Job job,Modpacks.Plan plan){
        if(job.state!=State.CONFIRM)return;
        job.request=job.request.confirmed(plan);job.done=0;job.total=-1;job.note="";
        job.state=State.WAITING;save();schedule();
    }
    synchronized void pause(Job j){
        if(j.state!=State.RUNNING&&j.state!=State.WAITING)return;
        j.state=State.PAUSED;j.speed=0;j.note="已保留下载进度";stop(j);save();
    }
    synchronized void resume(Job j){
        if(j.state!=State.PAUSED&&j.state!=State.FAILED)return;
        j.state=State.WAITING;j.note="";save();schedule();
    }
    synchronized void cancel(Job j){
        if(j.state.finished()||j.state==State.INSTALLING)return;
        j.state=State.CANCELLED;j.speed=0;j.note="";stop(j);save();
    }
    synchronized void clearFinished(){jobs.removeIf(j->j.state.finished()&&!j.started);save();}
    private void stop(Job j){
        if(!j.started)return;
        j.stop=true;
        var proc=j.process;
        if(proc!=null)stopWorker(proc);
    }
    private static void stopWorker(Process proc){
        signal(proc,"stop");
        // An unresponsive server may still be sending headers. Only the
        // uncommitted process can ever reach this timeout.
        CompletableFuture.delayedExecutor(4,TimeUnit.SECONDS).execute(()->{
            if(proc.isAlive())proc.destroyForcibly();
        });
    }
    private static void signal(Process proc,String value){
        try{var out=proc.getOutputStream();out.write((value+"\n").getBytes(UTF_8));out.flush();}
        catch(IOException ignored){/* The worker has already exited. */}
    }
    private void schedule(){
        if(closing)return;
        for(int i=jobs.size()-1;i>=0&&running<3;i--){
            Job j=jobs.get(i);if(j.state!=State.WAITING||j.started)continue;
            // A power failure can leave an uncommitted pack directory. Never
            // overwrite it. The new instance still reuses the partial cache.
            var r=j.request;
            if(r.kind==Kind.PACK&&Files.exists(Versions.directory(r.instance))&&!Versions.installed(r.instance)){
                j.request=r.packRequest(r.name,r.instance.split("[+]",2)[0]);save();
            }
            j.started=true;j.stop=false;j.state=State.RUNNING;j.note="正在准备";running++;
            String javaBin=runtime.get();
            pool.submit(()->run(j,javaBin));
        }
    }
    private Process start(Job job,String bin)throws Exception{
        var command=new ArrayList<>(List.of(Engine.currentJava(),
            "-Djava.awt.headless=true","-Xms16m","-Xmx256m","-XX:+UseSerialGC","-XX:ActiveProcessorCount=3",
            "-Duser.home="+System.getProperty("user.home")));
        if(Boolean.getBoolean("mclg.macBundle"))command.add("-Dmclg.macBundle=true");
        if(System.getProperty("mclg.dir")!=null)command.add("-Dmclg.dir="+Engine.home);
        command.addAll(List.of("-cp",Updates.current().toString(),"DownloadWorker",bin,String.valueOf(DownloadSources.preference)));
        return new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }
    private void run(Job j,String bin){
        Process proc=null;
        String failure="下载进程提前退出";
        boolean success=false;
        try{
            proc=start(j,bin);
            // Only an approved plan goes over the pipe. Never pass login data.
            proc.getOutputStream().write((JSON.toJson(j.request)+"\n").getBytes(UTF_8));
            proc.getOutputStream().flush();
            synchronized(this){j.process=proc;if(j.stop)stopWorker(proc);}
            try(var in=new BufferedReader(new InputStreamReader(proc.getInputStream(),UTF_8))){
                for(String line;(line=in.readLine())!=null;){
                    if(!line.startsWith("MCLG "))continue;
                    Event event=JSON.fromJson(line.substring(5),Event.class);
                    synchronized(this){
                        if(j.stop)continue;
                        switch(event.type){
                            case "progress"->{
                                j.done=event.done;j.total=event.total;j.speed=event.speed;j.note=event.text;
                                if(System.nanoTime()-lastSaved>3_000_000_000L)save();
                            }
                            case "commit"->{
                                j.state=State.INSTALLING;j.speed=0;j.note="正在应用已校验的文件";save();
                                signal(proc,"commit");
                            }
                            case "done"->{success=true;j.done=event.done;j.total=event.total;}
                            case "error"->failure=event.text;
                        }
                    }
                }
            }
            if(proc.waitFor()!=0)success=false;
        }catch(Exception e){failure=e.toString();success=false;}
        finally{
            if(proc!=null&&proc.isAlive())proc.destroy();
            boolean notify;
            synchronized(this){
                notify=!j.stop&&!closing;
                if(!j.stop){
                    j.state=success?(j.request.kind==Kind.MANIFEST?State.CONFIRM:State.DONE):State.FAILED;
                    j.note=success?"":failure;
                }
                j.speed=0;j.process=null;j.started=false;running--;save();schedule();
            }
            if(notify)changed.accept(j);
        }
    }
    synchronized void close(){
        closing=true;
        for(Job j:jobs)if(j.started&&j.state!=State.INSTALLING){
            if(j.state==State.RUNNING)j.state=State.WAITING;
            stop(j);
        }
        save();pool.shutdown();
    }
    boolean awaitClose(long seconds)throws InterruptedException{return pool.awaitTermination(seconds,TimeUnit.SECONDS);}
}
