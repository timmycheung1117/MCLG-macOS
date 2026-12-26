package mclg.mac;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Legacy clients ask GLFW for a per-window icon, unsupported by Cocoa. Keep the Dock icon.
@Mixin(targets="net.minecraft.class_1041",remap=false)
abstract class MacWindow {
    @Inject(method="method_4491(Ljava/io/InputStream;Ljava/io/InputStream;)V",
            at=@At("HEAD"),cancellable=true,remap=false,require=0)
    private void mclgUseDockIcon(CallbackInfo callback){callback.cancel();}
}
