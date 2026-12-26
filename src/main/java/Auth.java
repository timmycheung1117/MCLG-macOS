import com.google.gson.*;
import java.awt.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.*;

final class Auth extends Catalog {
    static final String MS="https://login.microsoftonline.com/consumers/oauth2/v2.0/";
    static final String MC="https://api.minecraftservices.com/";
    static boolean validClient(String id){return id.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");}
    static final Gson gson=new Gson();
    static final class Account {
        String skinUrl;boolean slim;
        List<OnlineLook.Cape> capes=List.of();
        final UUID id;
        final String name,token,client,xuid;
        Account(String hex,String name,String token,String client,String xuid)throws IOException{
            if(!hex.matches("[a-fA-F0-9]{32}")||!name.matches("[A-Za-z0-9_]{1,16}")||token.isBlank())
                throw new IOException("Minecraft 角色资料不完整");
            id=UUID.fromString(hex.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.+)","$1-$2-$3-$4-$5"));
            this.name=name;this.token=token;this.client=client;this.xuid=xuid;
        }
    }
    static HttpRequest.Builder request(String url){
        return HttpRequest.newBuilder(URI.create(url)).header("Accept","application/json").timeout(Duration.ofSeconds(30));
    }
    static JsonObject send(HttpRequest.Builder req,String stage,boolean poll)throws Exception{
        var res=http.send(req.build(),HttpResponse.BodyHandlers.ofString());
        int code=res.statusCode();
        if(code==404&&stage.equals("Minecraft 角色"))throw new IOException("此账号没有 Java 版角色。请确认已购买或拥有有效订阅，并已创建角色。");
        JsonObject data;
        try{data=JsonParser.parseString(res.body()).getAsJsonObject();}
        catch(Exception e){throw new IOException(stage+" 服务暂时不可用，HTTP "+code);}
        if(code/100==2)return data;
        String err=data.has("error")&&data.get("error").isJsonPrimitive()?s(data,"error"):"";
        if(poll&&Set.of("authorization_pending","slow_down").contains(err))return data;
        String tip=switch(err){
            case "authorization_declined","access_denied"->"已拒绝授权";
            case "expired_token","bad_verification_code"->"授权码过期，请重新登录";
            case "invalid_client","unauthorized_client","invalid_request","invalid_grant","invalid_scope"->"请检查公开应用 ID、个人微软账号支持及公用客户端设备代码授权配置";
            default->stage.equals("Minecraft 登录")&&code==403?"请确认应用 ID 已获 Minecraft 服务授权":
                stage.equals("Xbox 授权")?"请确认账号已有 Xbox 资料，并检查家庭隐私与年龄设置":"请检查网络和账号权限";
        };
        throw new IOException(stage+"失败（HTTP "+code+"）\n"+tip);
    }
    static JsonObject form(String endpoint,String body)throws Exception{
        return send(request(MS+endpoint).header("Content-Type","application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body)),"微软登录",endpoint.equals("token"));
    }
    static JsonObject post(String uri,Object payload,String stage)throws Exception{
        return send(request(uri).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(gson.toJson(payload))),stage,false);
    }
    static String authorize(String client,JFrame owner)throws Exception{
        var device=form("devicecode","client_id="+enc(client)+"&scope="+enc("XboxLive.signin"));
        String code=s(device,"user_code");
        URI verify=URI.create(s(device,"verification_uri"));
        if(!"https".equals(verify.getScheme())||!Set.of("microsoft.com","www.microsoft.com","login.microsoftonline.com","login.live.com").contains(verify.getHost()))
            throw new IOException("未识别的微软授权页面");
        var cancelled=new AtomicBoolean();
        JDialog[] window=new JDialog[1];
        SwingUtilities.invokeAndWait(()->{
            JDialog dialog=new JDialog(owner,"微软正版登录",false);window[0]=dialog;
            var pane=new JPanel(new GridLayout(0,1,6,8));pane.setBorder(BorderFactory.createEmptyBorder(20,25,20,25));
            pane.add(new JLabel("在微软页面输入下方代码，并确认授权给你信任的应用。"));
            JTextField field=new JTextField(code);field.setEditable(false);field.setHorizontalAlignment(JTextField.CENTER);
            field.setFont(new Font("Monospaced",Font.BOLD,24));pane.add(field);
            pane.add(new JLabel(verify+"     请勿分享此代码。"));
            JButton open=new JButton("打开微软登录页面"),cancel=new JButton("取消登录");
            open.addActionListener(e->{try{Desktop.getDesktop().browse(verify);}catch(Exception ex){field.selectAll();}});
            cancel.addActionListener(e->{cancelled.set(true);dialog.dispose();});
            dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
            dialog.addWindowListener(new java.awt.event.WindowAdapter(){public void windowClosing(java.awt.event.WindowEvent e){cancel.doClick();}});
            pane.add(open);pane.add(cancel);dialog.setContentPane(pane);dialog.pack();dialog.setLocationRelativeTo(owner);dialog.setVisible(true);
            open.doClick();
        });
        try{
            int delay=device.has("interval")?Math.max(1,device.get("interval").getAsInt()):5;
            long end=System.nanoTime()+Duration.ofSeconds(device.get("expires_in").getAsLong()).toNanos();
            while(System.nanoTime()<end){
                for(int i=0;i<delay*5;i++){if(cancelled.get())throw new IOException("已取消登录");Thread.sleep(200);}
                var result=form("token","grant_type="+enc("urn:ietf:params:oauth:grant-type:device_code")+"&client_id="+enc(client)+"&device_code="+enc(s(device,"device_code")));
                if(cancelled.get())throw new IOException("已取消登录");
                if(result.has("access_token"))return s(result,"access_token");
                if("slow_down".equals(s(result,"error")))delay+=5;
            }
            throw new IOException("授权已过期，请重新登录");
        }finally{SwingUtilities.invokeLater(window[0]::dispose);}
    }
    static Account login(String client,JFrame owner)throws Exception{
        if(!validClient(client))throw new IOException("请填写微软应用的公开 Client ID（UUID 格式）");
        String ms=authorize(client,owner);
        var xbox=post("https://user.auth.xboxlive.com/user/authenticate",Map.of("Properties",
            Map.of("AuthMethod","RPS","SiteName","user.auth.xboxlive.com","RpsTicket","d="+ms),
            "RelyingParty","http://auth.xboxlive.com","TokenType","JWT"),"Xbox 登录");
        var xsts=post("https://xsts.auth.xboxlive.com/xsts/authorize",Map.of("Properties",
            Map.of("SandboxId","RETAIL","UserTokens",List.of(s(xbox,"Token"))),
            "RelyingParty","rp://api.minecraftservices.com/","TokenType","JWT"),"Xbox 授权");
        var info=xsts.getAsJsonObject("DisplayClaims").getAsJsonArray("xui").get(0).getAsJsonObject();
        var login=post(MC+"authentication/login_with_xbox",Map.of("identityToken","XBL3.0 x="+s(info,"uhs")+";"+s(xsts,"Token")),"Minecraft 登录");
        String token=s(login,"access_token");
        var profile=send(request(MC+"minecraft/profile").header("Authorization","Bearer "+token).GET(),"Minecraft 角色",false);
        var account=new Account(s(profile,"id"),s(profile,"name"),token,client,info.has("xid")?s(info,"xid"):"");
        readProfile(account,profile);
        return account;
    }
    static void readProfile(Account account,JsonObject profile){
        account.capes=OnlineLook.capes(profile);
        account.skinUrl=null;
        if(profile.has("skins")&&profile.get("skins").isJsonArray())for(var entry:profile.getAsJsonArray("skins")){
            var skin=entry.getAsJsonObject();
            if("ACTIVE".equals(optional(skin,"state"))){
                account.skinUrl=optional(skin,"url");account.slim="SLIM".equals(optional(skin,"variant"));break;
            }
        }
    }
}
