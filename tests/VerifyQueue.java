import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;

class VerifyQueue {
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    static void waitFor(BooleanSupplier ok,DownloadQueue queue)throws Exception{
        for(int i=0;i<350;i++){if(ok.getAsBoolean())return;Thread.sleep(75);}
        for(var job:queue.list())System.err.println(job.request.name()+" "+job.state+" "+job.note+" "+job.done);
        throw new AssertionError("queue did not reach expected state");
    }
    static void fixture(String id,VerifyResume.Host host)throws Exception{
        var data=new JsonObject();data.addProperty("id",Loaders.version(id));
        data.addProperty("mainClass","test");data.add("libraries",new JsonArray());
        var index=VerifySpeed.put("assets/indexes/410.json","{\"objects\":{}}".getBytes());
        index.addProperty("id","410");data.add("assetIndex",index);
        var client=new JsonObject();client.addProperty("url",host.url());
        client.addProperty("size",host.data.length);client.addProperty("sha1",VerifySpeed.digest(host.data));
        var downloads=new JsonObject();downloads.add("client",client);data.add("downloads",downloads);
        Versions.write(Versions.directory(id).resolve("installed.json"),new Versions.Profile(id,"test",data,Loaders.empty(data)));
    }
    static DownloadQueue make(){
        return new DownloadQueue(Engine.home.resolve("queue.json"),()->"java",j->{},s->{throw new AssertionError(s);});
    }
    static byte[] bytes(int seed){byte[] data=new byte[450000];new Random(seed).nextBytes(data);return data;}
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("queue-");
        System.setProperty("mclg.dir",dir.toString());System.setProperty("user.home",dir.toString());
        var queue=make();
        try(var a=new VerifyResume.Host(bytes(1),50);var b=new VerifyResume.Host(bytes(2),50);
            var c=new VerifyResume.Host(bytes(3),55);var d=new VerifyResume.Host(bytes(4),45)){
            String[] ids={"1.21.1-vanilla","1.21.2-vanilla","1.21.3-vanilla","1.21.4-vanilla"};
            var hosts=List.of(a,b,c,d);
            for(int i=0;i<4;i++)fixture(ids[i],hosts.get(i));
            var first=queue.add(DownloadQueue.Request.repair(ids[0]));
            var second=queue.add(DownloadQueue.Request.repair(ids[1]));
            var third=queue.add(DownloadQueue.Request.repair(ids[2]));
            var fourth=queue.add(DownloadQueue.Request.repair(ids[3]));
            waitFor(()->first.done>0&&second.done>0&&third.done>0,queue);
            check(fourth.state==DownloadQueue.State.WAITING&&first.speed>0,"parallel limit");
            queue.pause(first);queue.cancel(third);long prev=second.done;
            waitFor(()->fourth.done>0&&second.done>prev,queue);
            check(first.state==DownloadQueue.State.PAUSED&&third.state==DownloadQueue.State.CANCELLED,"isolation");
            queue.close();check(queue.awaitClose(12),"close");
            b.delay=2;d.delay=2;
            var restored=make();restored.restore();
            var list=restored.list();
            waitFor(()->list.get(0).state==DownloadQueue.State.DONE&&list.get(2).state==DownloadQueue.State.DONE,restored);
            check(list.get(3).state==DownloadQueue.State.PAUSED&&list.get(1).state==DownloadQueue.State.CANCELLED,"restart policy");
            check(b.offsets.stream().anyMatch(v->v>0)&&d.offsets.stream().anyMatch(v->v>0),"checkpoint reuse");
            a.delay=2;restored.resume(list.get(3));
            waitFor(()->list.get(3).state==DownloadQueue.State.DONE,restored);
            for(int i=0;i<4;i++){
                var client=Engine.cache.resolve("clients/"+ids[i]+".jar");
                check(i==2?Files.notExists(client):Arrays.equals(hosts.get(i).data,Files.readAllBytes(client)),"instance "+i);
            }
            restored.clearFinished();check(restored.list().isEmpty(),"clear history");
            Files.writeString(Engine.cache.resolve("client.jar"),"fixture");
            Versions.select("26.1");
            var source=new VerifyResourceUpdates.Fixture();
            var previous=source.previous("sleep",0,false,false);
            var mods=source.scan(0);
            check(mods.offers().size()==1,"mod update fixture");
            var changes=DownloadQueue.Request.updates("26.1","模组",mods.offers());
            var pack=source.add("colors",2);
            var files=Catalog.proposal(pack,2,source).required();
            var resources=restored.add(DownloadQueue.Request.files("26.1",files));
            var update=restored.add(changes);
            waitFor(()->resources.state==DownloadQueue.State.DONE&&update.state==DownloadQueue.State.DONE,restored);
            check(Files.exists(Engine.game.resolve("resourcepacks/colors.zip"))&&
                  Files.exists(Engine.game.resolve("mods/sleep.jar.disabled"))&&Files.notExists(previous),"queued installation");
            restored.close();
            System.out.println("PASS 3 concurrent workers, independent pause, cancel, resume, automatic restore, offsets and isolated installs");
        }finally{queue.close();queue.awaitClose(10);Loaders.cleanup(dir);}
    }
}
