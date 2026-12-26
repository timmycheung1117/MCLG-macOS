package mclg.appearance;


import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;

// Shared by the Fabric mixin and the launcher appearance extension.
public final class Textures {
    private static final boolean named=Boolean.getBoolean("mclg.named");
    private static final boolean slim=Boolean.getBoolean("mclg.slim");
    private static final UUID player=UUID.fromString(System.getProperty("mclg.player"));
    private static Method profile,uuid;
    private static Object skin,cape,previous,replacement;
    private static boolean ready,failed;
    private static ClassLoader loader;
    private static String method(String key,String official){
        return named?System.getProperty("mclg.map."+key,official):"method_"+key;
    }
    private static Class<?> type(String official,String intermediary)throws Exception{
        return Class.forName(named?System.getProperty("mclg.map."+intermediary,official):"net.minecraft.class_"+intermediary,true,loader);
    }
    private static boolean local(Object info)throws Exception{
        if(failed)return false;
        if(profile==null){
            loader=info.getClass().getClassLoader();
            profile=info.getClass().getMethod(method("2966","getProfile"));
            try{uuid=profile.getReturnType().getMethod("id");}
            catch(NoSuchMethodException old){uuid=profile.getReturnType().getMethod("getId");}
        }
        if(!player.equals(uuid.invoke(profile.invoke(info))))return false;
        if(!ready){
            if(Boolean.getBoolean("mclg.skin"))skin=load("skin");
            if(Boolean.getBoolean("mclg.cape"))cape=load("cape");
            ready=true;
        }
        return true;
    }
    private static Object id(String path)throws Exception{
        var key=type("net.minecraft.resources.Identifier","2960");
        try{return key.getMethod(method("60655","fromNamespaceAndPath"),String.class,String.class).invoke(null,"mclg",path);}
        catch(NoSuchMethodException old){return key.getConstructor(String.class,String.class).newInstance("mclg",path);}
    }
    private static Object load(String part)throws Exception{
        var client=type("net.minecraft.client.Minecraft","310");
        var mc=client.getMethod(method("1551","getInstance")).invoke(null);
        var manager=client.getMethod(method("1531","getTextureManager")).invoke(mc);
        Object key=id("textures/"+part+".png");
        if(named)for(var method:manager.getClass().getMethods()){
            if(!method.getName().equals("registerProvider")||method.getParameterCount()!=2)continue;
            var provider=Class.forName("net.minecraft.client.renderer.texture.Base64TextureProvider2d",true,loader);
            String image=Base64.getEncoder().encodeToString(Files.readAllBytes(Path.of("looks",part+".png")));
            method.invoke(manager,key,provider.getConstructor(String.class).newInstance(image));
            return key;
        }
        var nativeImage=type("com.mojang.blaze3d.platform.NativeImage","1011");
        var texture=type("net.minecraft.client.renderer.texture.DynamicTexture","1043");
        Object image,tex;
        try(var in=Files.newInputStream(Path.of("looks",part+".png"))){
            image=nativeImage.getMethod(method("4309","read"),InputStream.class).invoke(null,in);
        }
        try{tex=texture.getConstructor(Supplier.class,nativeImage).newInstance((Supplier<String>)()->"MCLG "+part,image);}
        catch(NoSuchMethodException old){tex=texture.getConstructor(nativeImage).newInstance(image);}
        String register=method("4616","register");
        for(var method:manager.getClass().getMethods()){
            var types=method.getParameterTypes();
            if(method.getName().equals(register)&&types.length==2&&types[0].isInstance(key)&&types[1].isInstance(tex)){
                method.invoke(manager,key,tex);return key;
            }
        }
        throw new NoSuchMethodException(register);
    }
    private static Object asset(Class<?> expected,Object key,String part)throws Exception{
        if(expected.isInstance(key))return key;
        // From 1.21.9 the skin record contains an asset with a separate texture path.
        var asset=type("net.minecraft.core.ClientAsset$ResourceTexture","12079$class_10726");
        return asset.getConstructor(key.getClass(),key.getClass()).newInstance(id(part),key);
    }
    private static Object model(Class<?> type)throws Exception{
        for(Object value:type.getEnumConstants()){
            if(((Enum<?>)value).name().equalsIgnoreCase("slim"))return slim?value:other(type,value);
            for(Field field:type.getDeclaredFields()){
                if(field.getType()!=String.class||Modifier.isStatic(field.getModifiers()))continue;
                field.setAccessible(true);
                if("slim".equalsIgnoreCase((String)field.get(value)))return slim?value:other(type,value);
            }
        }
        throw new IOException("Unknown Minecraft skin model");
    }
    private static Object other(Class<?> type,Object value){
        for(Object candidate:type.getEnumConstants())if(candidate!=value)return candidate;
        return value;
    }
    private static void failure(Exception error){
        failed=true;System.err.println("MCLG: local appearance could not be applied");error.printStackTrace();
    }
    public static Object apply(Object base,Object info,String part){
        try{
            if(!local(info))return base;
            if(!part.equals("record")){
                Object value=switch(part){case "skin"->skin;case "cape"->cape;default->skin==null?null:(slim?"slim":"default");};
                return value==null?base:value;
            }
            if(base==null)return null;
            if(base!=previous){
                // Preserve unmodified layers, including the player's elytra and model.
                var record=base.getClass();
                var components=record.getRecordComponents();
                Class<?>[] signature=new Class<?>[components.length];
                Object[] args=new Object[components.length];
                for(int i=0;i<args.length;i++){
                    signature[i]=components[i].getType();
                    var field=record.getDeclaredField(components[i].getName());field.setAccessible(true);
                    args[i]=field.get(base);
                }
                int capeIndex=signature[1]==String.class?2:1;
                if(skin!=null){
                    args[0]=asset(signature[0],skin,"skin");
                    if(capeIndex==2)args[1]=null;
                    for(int i=0;i<signature.length;i++)if(signature[i].isEnum())args[i]=model(signature[i]);
                }
                if(cape!=null)args[capeIndex]=asset(signature[capeIndex],cape,"cape");
                if(signature[args.length-1]==boolean.class)args[args.length-1]=false;
                replacement=record.getConstructor(signature).newInstance(args);
                previous=base;
            }
            return replacement;
        }catch(Exception e){failure(e);return base;}
    }
}
