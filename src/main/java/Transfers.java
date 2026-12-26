import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

// Range workers never wait on the pools that schedule whole files. Limit extra connections
// across the launcher, even while a modpack and Minecraft are downloading together.
final class Transfers extends Engine {
    private static final Semaphore slots=new Semaphore(32);
    private static final ExecutorService lanes=Executors.newFixedThreadPool(32,r->{
        var thread=new Thread(r,"MCLG range");thread.setDaemon(true);return thread;
    });
    private static final java.util.concurrent.atomic.LongAdder received=new java.util.concurrent.atomic.LongAdder();
    static long bytes(){return received.sum();}
    private static final ScheduledExecutorService watch=Executors.newSingleThreadScheduledExecutor(r->{
        var t=new Thread(r,"MCLG network timeout");t.setDaemon(true);return t;
    });
    // BodyHandlers.ofInputStream completes as soon as headers arrive. Bound stalled reads too.
    private static final class Meter extends FilterInputStream {
        volatile long last=System.nanoTime();
        private final ScheduledFuture<?> deadline;
        private final DownloadProgress.Part progress;
        long transferred;
        Meter(InputStream in,DownloadProgress.Part progress){
            super(in);this.progress=progress;
            deadline=watch.scheduleAtFixedRate(()->{
                if(System.nanoTime()-last>TimeUnit.SECONDS.toNanos(35))try{in.close();}catch(IOException ignored){}
            },35,10,TimeUnit.SECONDS);
        }
        public int read(byte[] bytes,int offset,int length)throws IOException{
            int n=super.read(bytes,offset,length);
            if(n>0){received.add(n);transferred+=n;if(progress!=null)progress.current.addAndGet(n);last=System.nanoTime();}
            return n;
        }
        public void close()throws IOException{deadline.cancel(false);super.close();}
    }
    private static final HttpClient mirrorClient=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(6)).build();
    private static final HttpClient ranges=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(12)).build();
    // Distribute a large asset index over a few reusable HTTP/2 connections.
    // Only the public game object CDN uses this pool, never API or login calls.
    private static class ObjectsCDN {
        static final HttpClient[] clients={http,client(),client(),client()};
        static HttpClient client(){
            return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(12)).build();
        }
    }
    private static HttpResponse<InputStream> request(String url,boolean pack,String range,boolean gzip)throws Exception{
        URI uri=pack?Modpacks.source(url,false):URI.create(url);
        for(int n=0;n<=4;n++){
            boolean mirror=!pack&&DownloadSources.HOST.equals(uri.getHost());
            var builder=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(mirror?10:22)).header("User-Agent",USER_AGENT);
            if(range!=null)builder.header("Range","bytes="+range);
            if(gzip)builder.header("Accept-Encoding","gzip");
            HttpClient client=mirror?mirrorClient:range!=null?ranges:http;
            if(range==null&&"resources.download.minecraft.net".equals(uri.getHost()))
                client=ObjectsCDN.clients[url.hashCode()&3];
            var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
            int code=response.statusCode();
            if(code==200||range!=null&&code==206)return response;
            response.body().close();
            if(!pack||!Set.of(301,302,303,307,308).contains(code))throw new IOException("HTTP "+code+" · "+uri.getHost());
            String next=response.headers().firstValue("location").orElseThrow(()->new IOException("下载地址缺失"));
            uri=Modpacks.source(uri.resolve(next).toString(),true);
        }
        throw new IOException("整合包下载重定向过多");
    }
    static InputStream json(String url)throws Exception{
        var r=request(url,false,null,true);
        if(!"gzip".equalsIgnoreCase(r.headers().firstValue("Content-Encoding").orElse("")))return r.body();
        try{return new GZIPInputStream(r.body(),32768);}
        catch(IOException e){r.body().close();throw e;}
    }
    static boolean download(FileTask task,Path temp,boolean pack,boolean allowRanges)throws Exception{
        String alt=pack||!task.hash().matches("[0-9a-fA-F]{40}")?null:DownloadSources.mirror(task.url());
        if(alt!=null){
            boolean mirror=DownloadSources.firstMirror(task.url());
            var alternate=new FileTask(task.path(),alt,task.hash(),task.size());
            try{
                if(transfer(mirror?alternate:task,temp,false,allowRanges))return true;
            }catch(IOException failure){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            }
            boolean valid=transfer(mirror?task:alternate,temp,false,allowRanges);
            if(valid)DownloadSources.preferBackup(task.url(),!mirror);
            return valid;
        }
        return transfer(task,temp,pack,allowRanges);
    }
    private static boolean transfer(FileTask task,Path temp,boolean pack,boolean allowRanges)throws Exception{
        long size=task.size();
        DownloadProgress.Part progress;
        long mib=1024*1024;
        int wanted=size>=16*mib?16:size>=8*mib?12:size>=4*mib?8:size>=2*mib?6:size>=mib?4:size>=mib/2?2:1;
        // Keep spare lanes useful when several large downloads overlap.
        int extra=allowRanges?Math.min(wanted-1,slots.availablePermits()):0;
        while(extra>0&&!slots.tryAcquire(extra))extra/=2;
        if(extra>0){
            try{
                try{return split(task,temp,pack,extra+1,DownloadProgress.begin(task.hash(),size));}
                catch(IOException failed){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    // A proxy may reject or rewrite Range headers. Retry as a normal GET.
                }
            }finally{slots.release(extra);}
        }
        progress=DownloadProgress.begin(task.hash(),size);
        var response=request(task.url(),pack,null,false);
        if(progress!=null){
            progress.current.set(0);
            if(size<0)progress.size=response.headers().firstValueAsLong("Content-Length").orElse(-1);
        }
        try(var in=new Meter(response.body(),progress)){
            return copyVerified(in,temp,task.hash());
        }
    }
    private static boolean split(FileTask task,Path temp,boolean pack,int count,DownloadProgress.Part progress)throws Exception{
        long step=task.size()/count;
        var first=request(task.url(),pack,"0-"+(step-1),false);
        var workers=new ArrayList<Future<?>>();
        try(var in=new Meter(first.body(),progress)){
            if(first.statusCode()==200)return copyVerified(in,temp,task.hash());
            try(var file=FileChannel.open(temp,StandardOpenOption.READ,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING)){
                for(int i=1;i<count;i++){
                    long from=step*i,end=i==count-1?task.size():step*(i+1);
                    workers.add(lanes.submit(()->{
                        for(int attempt=0;attempt<2;attempt++){
                            try{
                                var r=request(task.url(),pack,from+"-"+(end-1),false);
                                try(var part=new Meter(r.body(),progress)){
                                    try{write(r,part,file,from,end,task.size());}
                                    catch(IOException e){
                                        if(progress!=null)progress.current.addAndGet(-part.transferred);
                                        throw e;
                                    }
                                }
                                break;
                            }catch(IOException e){
                                if(attempt!=0||!file.isOpen()||Thread.currentThread().isInterrupted())throw e;
                            }
                        }
                        return null;
                    }));
                }
                write(first,in,file,0,step,task.size());
                // Hash completed ranges in order while later ones are still arriving.
                var digest=java.security.MessageDigest.getInstance(task.hash().length()==40?"SHA-1":"SHA-512");
                var bytes=ByteBuffer.allocate(65536);
                for(int i=0;i<count;i++){
                    if(i!=0)try{workers.get(i-1).get();}
                    catch(ExecutionException e){throw new IOException("分段传输失败",e.getCause());}
                    long end=i==count-1?task.size():step*(i+1);
                    for(long pos=i*step;pos<end;){
                        bytes.clear().limit((int)Math.min(bytes.capacity(),end-pos));
                        int n=file.read(bytes,pos);
                        if(n<=0)throw new EOFException("分段校验不完整");
                        digest.update(bytes.array(),0,n);
                        pos+=n;
                    }
                }
                return file.size()==task.size()&&HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(task.hash());
            }finally{for(var job:workers)job.cancel(true);}
        }
    }
    private static void write(HttpResponse<?> response,InputStream in,FileChannel file,long pos,long end,long size)throws Exception{
        String expected="bytes "+pos+"-"+(end-1)+"/"+size;
        if(response.statusCode()!=206||!expected.equalsIgnoreCase(response.headers().firstValue("Content-Range").orElse("")))
            throw new IOException("下载分段范围不符");
        var bytes=new byte[65536];
        var block=ByteBuffer.wrap(bytes);
        for(int n;(n=in.readNBytes(bytes,0,bytes.length))!=0;){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            if(n>end-pos)throw new IOException("分段数据过长");
            block.clear().limit(n);
            while(block.hasRemaining())pos+=file.write(block,pos);
        }
        if(pos!=end)throw new EOFException("分段下载不完整");
    }
}
