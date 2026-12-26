package mclg.appearance;

import java.io.*;
import java.lang.instrument.*;
import java.security.ProtectionDomain;
import java.util.*;
import org.objectweb.asm.*;

// Only intercept the local appearance getters. The installed client stays unchanged.
public final class LookAgent implements ClassFileTransformer {
    private final Map<String,String> parts=new HashMap<>();
    private String target;
    private void names(String line){
        for(String pair:line.split(",")){
            String[] p=pair.split("=",2);
            System.setProperty("mclg.map."+p[0],p[1]);
        }
    }
    private String name(String key,String fallback){return System.getProperty("mclg.map."+key,fallback);}
    private void configure(String args)throws Exception{
        String[] a=args.split(":");
        String version=a[0],loader=a[1];
        boolean old=version.startsWith("1.");
        boolean legacy=version.matches("1[.](1[4-9]([.][0-9]+)?|20([.]1)?)");
        boolean mcp=version.matches("1[.]1[456]([.][0-9]+)?");
        if(old&&loader.equals("vanilla")){
            try(var in=new BufferedReader(new InputStreamReader(LookAgent.class.getResourceAsStream("/vanilla.txt")))){
                String line=in.lines().filter(s->s.startsWith(version+" ")).findFirst().orElseThrow();
                names(line.substring(version.length()+1));
            }
        }else if(old){
            if(mcp){
                names("640=net.minecraft.client.network.play.NetworkPlayerInfo,2960=net.minecraft.util.ResourceLocation,1011=net.minecraft.client.renderer.texture.NativeImage,1043=net.minecraft.client.renderer.texture.DynamicTexture,4309=func_195713_a,1551=func_71410_x,1531=func_110434_K,2966=func_178845_a,2977=func_178851_f,2968=func_178837_g,2979=func_178861_h,4616=func_229263_a_");
            }else{
                if(!version.equals("1.21.11"))names("2960=net.minecraft.resources.ResourceLocation");
                if(loader.equals("forge")||version.equals("1.20.1"))
                    names("60655=m_339182_,4309=m_85058_,1551=m_91087_,1531=m_91097_,2966=m_105312_,52810=m_293823_,4616=m_118495_,2977=m_105336_,2968=m_105337_,2979=m_105338_");
            }
        }
        target=name("640","net.minecraft.client.multiplayer.PlayerInfo").replace('.','/');
        if(legacy){
            parts.put(name("2968","getSkinLocation"),"skin");
            parts.put(name("2979","getCapeLocation"),"cape");
            parts.put(name("2977","getModelName"),"model");
        }else parts.put(name("52810","getSkin"),"record");
    }
    public static void premain(String args,Instrumentation inst){
        try{
            LookAgent look=new LookAgent();look.configure(args);
            inst.addTransformer(look);
        }catch(Exception e){System.err.println("MCLG: appearance unavailable "+e);}
    }
    // Forge loads game classes in a separate module layer. Resolve the public
    // callback once through the system loader, then use only JDK types in-game.
    static final String CALLBACK="(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;";
    static final String HANDLE="Ljava/lang/invoke/MethodHandle;";
    static void link(MethodVisitor mv,String owner){
        mv.visitMethodInsn(Opcodes.INVOKESTATIC,"java/lang/invoke/MethodHandles","publicLookup","()Ljava/lang/invoke/MethodHandles$Lookup;",false);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC,"java/lang/ClassLoader","getSystemClassLoader","()Ljava/lang/ClassLoader;",false);
        mv.visitLdcInsn("mclg.appearance.Textures");
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL,"java/lang/ClassLoader","loadClass","(Ljava/lang/String;)Ljava/lang/Class;",false);
        mv.visitLdcInsn("apply");mv.visitLdcInsn(Type.getMethodType(CALLBACK));
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL,"java/lang/invoke/MethodHandles$Lookup","findStatic","(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)"+HANDLE,false);
        mv.visitFieldInsn(Opcodes.PUTSTATIC,owner,"mclg$look",HANDLE);
    }
    public byte[] transform(ClassLoader loader,String name,Class<?> prior,ProtectionDomain domain,byte[] bytes){
        if(!target.equals(name))return null;
        ClassReader reader=new ClassReader(bytes);
        ClassWriter writer=new ClassWriter(reader,ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9,writer){
            boolean initialized;
            public void visitEnd(){
                super.visitField(Opcodes.ACC_PRIVATE|Opcodes.ACC_STATIC|Opcodes.ACC_FINAL|Opcodes.ACC_SYNTHETIC,"mclg$look",HANDLE,null,null).visitEnd();
                if(!initialized){
                    var mv=super.visitMethod(Opcodes.ACC_STATIC,"<clinit>","()V",null,null);
                    mv.visitCode();link(mv,target);mv.visitInsn(Opcodes.RETURN);mv.visitMaxs(0,0);mv.visitEnd();
                }
                super.visitEnd();
            }
            public MethodVisitor visitMethod(int flags,String method,String desc,String sig,String[] exceptions){
                MethodVisitor mv=super.visitMethod(flags,method,desc,sig,exceptions);
                if(method.equals("<clinit>")){
                    initialized=true;
                    return new MethodVisitor(Opcodes.ASM9,mv){
                        public void visitCode(){super.visitCode();link(mv,target);}
                    };
                }
                String part=parts.get(method);
                if(part==null||!desc.startsWith("()L")||(flags&Opcodes.ACC_STATIC)!=0)return mv;
                return new MethodVisitor(Opcodes.ASM9,mv){
                    public void visitInsn(int op){
                        if(op==Opcodes.ARETURN){
                            visitFieldInsn(Opcodes.GETSTATIC,target,"mclg$look",HANDLE);
                            visitInsn(Opcodes.SWAP);
                            visitVarInsn(Opcodes.ALOAD,0);
                            visitLdcInsn(part);
                            visitMethodInsn(Opcodes.INVOKEVIRTUAL,"java/lang/invoke/MethodHandle","invokeExact",CALLBACK,false);
                            visitTypeInsn(Opcodes.CHECKCAST,Type.getReturnType(desc).getInternalName());
                        }
                        super.visitInsn(op);
                    }
                };
            }
        },0);
        return writer.toByteArray();
    }
}
