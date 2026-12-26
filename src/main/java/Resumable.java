import java.io.*;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

// Each file is a contiguous prefix of one deterministic range. Length is
// the checkpoint, so a process exit cannot leave a bitmap ahead of the data.
final class Resumable {
    private static final ExecutorService lanes=Executors.newFixedThreadPool(32,r->{
        var t=new Thread(r,"MCLG range");t.setDaemon(true);return t;
    });
    private static final Semaphore spare=new Semaphore(32);
    private static final Object[] locks=new Object[256];
    static {Arrays.setAll(locks,i->new Object());}
    private final Engine.FileTask file;
    private final DownloadSources.Route route;
    private final DownloadProgress.Part progress;
    private final boolean pack;
    private final Path whole;
    private final List<Path> parts=new ArrayList<>();
    private final long size,step;
    private final int count;
    private static final class NoRanges extends IOException{}
    private Resumable(Engine.FileTask file,Path dir,DownloadSources.Route route,boolean pack){
        this.file=file;this.route=route;this.pack=pack;
        size=file.size();
        String key=file.hash()+"-"+size;
        whole=dir.resolve(key+".part");
        long mib=1024*1024;
        count=size>=16*mib?16:size>=8*mib?12:size>=4*mib?8:size>=2*mib?6:size>=mib?4:size>=mib/2?2:1;
        step=size/count;
        if(count>1)for(int i=0;i<count;i++)parts.add(dir.resolve(key+"-"+count+"-"+i+".part"));
        progress=DownloadProgress.begin(file.hash(),size);
    }
    static void download(Engine.FileTask file,Path temp,DownloadSources.Route route,boolean pack)throws Exception{
        String hash=file.hash();
        if(!hash.matches("[0-9A-Fa-f]{40}|[0-9A-Fa-f]{128}"))throw new IOException("文件摘要格式无效");
        Path dir=Files.createDirectories(Engine.cache.resolve("partial"));
        if(Files.isSymbolicLink(dir))throw new IOException("续传缓存目录无效");
        int stripe=hash.hashCode()&255;
        synchronized(locks[stripe]){
            try(var owner=FileChannel.open(dir.resolve(stripe+".lock"),CREATE,WRITE,NOFOLLOW_LINKS);
                var lock=owner.lock()){
                if(Files.isRegularFile(file.target(),NOFOLLOW_LINKS)){
                    try(var input=Files.newInputStream(file.target(),NOFOLLOW_LINKS)){
                        if(Engine.copyVerified(input,temp,hash))return;
                    }
                }
                new Resumable(file,dir,route,pack).run(temp);
            }
        }
    }
    private static long length(Path path,long limit)throws IOException{
        if(!Files.exists(path,NOFOLLOW_LINKS))return 0;
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS))throw new IOException("续传文件无效");
        long n=Files.size(path);
        if(limit>=0&&n>limit){Files.delete(path);return 0;}
        return n;
    }
    private long end(int i){return i==count-1?size:step*(i+1);}
    private void clearParts()throws IOException{for(var p:parts)Files.deleteIfExists(p);}
    private void run(Path temp)throws Exception{
        boolean split=count>1&&!Files.exists(whole,NOFOLLOW_LINKS);
        for(int attempt=0;attempt<3;attempt++){
            Transfers.awaitResume();
            if(split){
                long saved=0;
                for(int i=0;i<count;i++)saved+=length(parts.get(i),end(i)-i*step);
                if(progress!=null)progress.current.set(saved);
                // With a busy pool, a single fresh GET is faster than queuing
                // sequential range requests. Always preserve existing ranges.
                if(saved==0&&spare.availablePermits()==0)split=false;
                else try{parallel();}
                catch(NoRanges ignored){split=false;}
            }
            if(!split){
                long saved=length(whole,size);
                if(progress!=null)progress.current.set(saved);
                read(whole,0,size,false,null);
            }
            Transfers.awaitResume();
            boolean valid;
            if(split){
                var inputs=new Enumeration<InputStream>(){
                    final Iterator<Path> paths=parts.iterator();
                    public boolean hasMoreElements(){return paths.hasNext();}
                    public InputStream nextElement(){
                        try{return Files.newInputStream(paths.next(),NOFOLLOW_LINKS);}
                        catch(IOException e){throw new UncheckedIOException(e);}
                    }
                };
                try(var all=new SequenceInputStream(inputs)){valid=Engine.copyVerified(all,temp,file.hash());}
                clearParts();
            }else{
                valid=Engine.valid(whole,file.hash());
                if(valid)Files.move(whole,temp,StandardCopyOption.REPLACE_EXISTING);
                else Files.deleteIfExists(whole);
                clearParts();
            }
            if(valid)return;
            // The final digest authenticates a mix of resumed and new ranges.
            // Never reuse any portion of a mismatching file.
            route.switchFrom(route.current(),false);
            split=false;
        }
        throw new IOException(file.path()+" · 文件校验失败");
    }
    private void parallel()throws Exception{
        int first=0;
        while(first<count&&length(parts.get(first),end(first)-first*step)==end(first)-first*step)first++;
        if(first==count)return;
        var extra=new ArrayList<Future<Void>>();
        AtomicInteger next=new AtomicInteger(first+1);
        Callable<Void> worker=()->{
            for(int i;(i=next.getAndIncrement())<count;)read(parts.get(i),step*i,end(i),true,null);
            return null;
        };
        // Wait for a valid 206 before opening the other ranges. Never issue
        // sixteen full GETs to a server that ignores the Range header.
        Runnable start=()->{
            int max=DownloadSources.MCIM.equals(java.net.URI.create(route.url(route.current())).getHost())?3:count-1;
            while(extra.size()<max&&next.get()<count&&spare.tryAcquire()){
                extra.add(lanes.submit(()->{try{return worker.call();}finally{spare.release();}}));
            }
        };
        Exception failure=null;
        try{
            read(parts.get(first),first*step,end(first),true,start);
            worker.call();
        }catch(Exception e){failure=e;}
        // Join every writer before fallback, validation or releasing the lock.
        boolean interrupted=Thread.interrupted();
        for(var job:extra)for(;;)try{job.get();break;}
        catch(InterruptedException e){interrupted=true;}
        catch(ExecutionException e){
            if(failure==null)failure=e.getCause() instanceof Exception cause?cause:e;
            break;
        }
        if(interrupted)throw new InterruptedException();
        if(failure!=null)throw failure;
    }
    private boolean matches(HttpResponse<?> response,long from,long end){
        String value=response.headers().firstValue("Content-Range").orElse("");
        if(size>=0)return value.equalsIgnoreCase("bytes "+from+"-"+(end-1)+"/"+size);
        var m=java.util.regex.Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matcher(value);
        try{return m.matches()&&Long.parseLong(m.group(1))==from&&Long.parseLong(m.group(2))==Long.parseLong(m.group(3))-1;}
        catch(NumberFormatException invalid){return false;}
    }
    private void read(Path path,long start,long end,boolean split,Runnable onRanges)throws Exception{
        int failures=0;
        for(;;){
            Transfers.awaitResume();
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            long saved=length(path,end-start),from=start+saved;
            if(end>=0&&from==end&&Files.exists(path,NOFOLLOW_LINKS))return;
            String range=split||saved>0?from+"-"+(end<0?"":Long.toString(end-1)):null;
            int index=route.current();
            Transfers.Stream stream=null;
            try{
                Transfers.activity=(saved>0?"续传 · ":"")+Transfers.label(route.url(index));
                stream=Transfers.open(route,index,pack,range,false);
                try(var in=stream){
                    if(in.aborted)throw new IOException("连接中断");
                    var r=in.response;
                    if(DownloadSources.MCIM.equals(java.net.URI.create(route.url(index)).getHost())&&
                        "cdn.modrinth.com".equals(r.uri().getHost()))Transfers.activity="Modrinth · 镜像回源";
                    if(r.statusCode()==206){
                        if(!matches(r,from,end)){
                            if(split)throw new NoRanges();
                            Files.deleteIfExists(path);
                            if(progress!=null)progress.current.addAndGet(-saved);
                            continue;
                        }
                        if(onRanges!=null){onRanges.run();onRanges=null;}
                    }else if(split){
                        if(start==0&&onRanges!=null){
                            if(progress!=null)progress.current.set(0);
                            receive(in,whole,0,size);
                        }
                        throw new NoRanges();
                    }else{
                        // HTTP 200 after an offset request is a fresh whole file.
                        // Truncate first. A full response must never be appended.
                        if(progress!=null)progress.current.addAndGet(-saved);
                        from=0;saved=0;
                    }
                    receive(in,path,saved,end-from);
                    return;
                }
            }catch(NoRanges e){throw e;}
            catch(IOException ex){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                if(stream!=null&&stream.suspended||Transfers.paused())continue;
                if(stream!=null&&stream.aborted&&route.current()!=index)continue;
                if(end<0&&saved>0&&ex.getMessage()!=null&&ex.getMessage().startsWith("HTTP 416")){
                    if(Engine.valid(path,file.hash()))return;
                    Files.deleteIfExists(path);
                    if(progress!=null)progress.current.addAndGet(-saved);
                }
                if(++failures>=Math.max(3,route.count()+1))throw new IOException(file.path()+" · "+ex.getMessage(),ex);
                if(!route.switchFrom(index,false))Thread.sleep(200L*failures);
            }
        }
    }
    private void receive(Transfers.Stream in,Path path,long offset,long remaining)throws Exception{
        long declared=in.response.headers().firstValueAsLong("Content-Length").orElse(-1);
        if(remaining>=0&&declared>=0&&declared!=remaining)throw new IOException("响应长度不符");
        if(progress!=null&&size<0&&declared>=0)progress.size=offset+declared;
        byte[] buf=new byte[65536];
        try(var out=Files.newOutputStream(path,CREATE,WRITE,offset>0?APPEND:TRUNCATE_EXISTING,NOFOLLOW_LINKS)){
            for(int n;(n=in.read(buf,buf.length))!=-1;){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                if(remaining>=0&&n>remaining)throw new IOException("响应超过分段长度");
                out.write(buf,0,n);
                if(progress!=null)progress.current.addAndGet(n);
                if(remaining>=0)remaining-=n;
            }
            if(in.aborted||remaining>0)throw new EOFException("分段下载未完成");
        }
    }
}
