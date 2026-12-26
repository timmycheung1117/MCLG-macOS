package mclg.mixins;
import mclg.appearance.Textures;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Use intermediary names before 26.1 and Mojang names in unobfuscated clients.
@Mixin(targets="net.minecraft.client.multiplayer.PlayerInfo",remap=false)
abstract class LocalLook {
    @Inject(method="getSkin",at=@At("RETURN"),cancellable=true,remap=false)
    private void mclgSkin(CallbackInfoReturnable<Object> result){result.setReturnValue(Textures.apply(result.getReturnValue(),this,"record"));}
}
@Mixin(targets="net.minecraft.class_640",remap=false)
abstract class RecordLook {
    @Inject(method="method_52810",at=@At("RETURN"),cancellable=true,remap=false)
    private void mclgSkin(CallbackInfoReturnable<Object> result){result.setReturnValue(Textures.apply(result.getReturnValue(),this,"record"));}
}
@Mixin(targets="net.minecraft.class_640",remap=false)
abstract class LegacyLook {
    @Inject(method="method_2968",at=@At("RETURN"),cancellable=true,remap=false)
    private void mclgSkin(CallbackInfoReturnable<Object> result){result.setReturnValue(Textures.apply(result.getReturnValue(),this,"skin"));}
    @Inject(method="method_2979",at=@At("RETURN"),cancellable=true,remap=false)
    private void mclgCape(CallbackInfoReturnable<Object> result){result.setReturnValue(Textures.apply(result.getReturnValue(),this,"cape"));}
    @Inject(method="method_2977",at=@At("RETURN"),cancellable=true,remap=false)
    private void mclgModel(CallbackInfoReturnable<Object> result){result.setReturnValue(Textures.apply(result.getReturnValue(),this,"model"));}
}
