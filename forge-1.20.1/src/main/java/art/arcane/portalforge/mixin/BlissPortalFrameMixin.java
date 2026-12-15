package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalMask;
import art.arcane.portalforge.BlissPortalLighting;
import art.arcane.portalforge.BlissPortalParticles;
import art.arcane.portalforge.BlissPortalTerrain;
import art.arcane.portalforge.PortalLoadTrace;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = IrisRenderingPipeline.class, remap = false)
abstract class BlissPortalFrameMixin {
    @Shadow @Final private RenderTargets renderTargets;
    @Unique private final BlissPortalLighting optics$lighting = new BlissPortalLighting();
    @Unique private final BlissPortalMask optics$mask = new BlissPortalMask(optics$lighting);
    @Unique private final BlissPortalTerrain optics$terrain = new BlissPortalTerrain();
    @Unique private boolean optics$blissFrame;
    @Unique private float optics$renderScale;
    @Unique private int optics$jitter;

    @Unique private static boolean optics$compatible() {
        String pack = Iris.getCurrentPackName();
        return "AuramBliss".equals(pack) || "AuramBliss.zip".equals(pack);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void optics$preparePrograms(CallbackInfo ci) {
        if (optics$compatible()) optics$terrain.warmup(optics$mask);
    }

    @Inject(method = "beginLevelRendering", at = @At("HEAD"))
    private void optics$clearPortalBindings(CallbackInfo ci) {
        optics$lighting.beginFrame();
        optics$blissFrame = optics$compatible();
        if (optics$blissFrame) {
            PortalLoadTrace.begin();
            optics$terrain.beginFrame(optics$mask, renderTargets, SystemTimeUniforms.COUNTER.getAsInt());
        }
        optics$mask.beginRiftFrame(optics$blissFrame ? optics$terrain : null);
        BlissPortalParticles.beginFrame(optics$blissFrame);
    }

    @Inject(method = "beginTranslucents", at = @At("HEAD"))
    private void optics$resolveApertures(CallbackInfo ci) {
        if (!optics$blissFrame) {
            return;
        }
        var active = Iris.getCurrentPack().orElseThrow();
        var options = active.getShaderPackOptions().getOptionValues();
        boolean taa = options.getBooleanValueOrDefault("TAA");
        float scale = taa && options.getBooleanValueOrDefault("TAA_UPSCALING")
            ? Float.parseFloat(options.getStringValueOrDefault("SCALE_FACTOR")) : 1.0F;
        int frame = SystemTimeUniforms.COUNTER.getAsInt();
        int jitter = taa ? frame & 7 : -1;
        optics$renderScale = scale;
        optics$jitter = jitter;
        int width = renderTargets.getCurrentWidth();
        int height = renderTargets.getCurrentHeight();
        var state = CapturedRenderingState.INSTANCE;
        var view = state.getGbufferModelView();
        var projection = state.getGbufferProjection();
        float time = SystemTimeUniforms.TIMER.getFrameTimeCounter();
        optics$lighting.viewport(width, height, scale, taa, projection, time);
        if (optics$mask.pending()) {
            optics$terrain.prepareViews();
            optics$mask.draw(view, projection, renderTargets.getDepthTexture(), width, height, scale, jitter, time, optics$terrain);
        }
        optics$lighting.validatePreviousMask(optics$mask);
        optics$terrain.render(optics$mask, view, projection, scale, jitter, frame, time, renderTargets,
            ((IrisRenderingPipeline) (Object) this).getFlippedAfterPrepare(),
            ((IrisRenderingPipeline) (Object) this).getSunPathRotation(), optics$lighting);
        optics$lighting.finishApertures(optics$mask);
    }

    @Inject(method = "beginTranslucents", at = @At("RETURN"))
    private void optics$drawDestinationTranslucents(CallbackInfo ci) {
        if (BlissPortalLighting.available()) {
            optics$terrain.renderTranslucents(optics$mask, CapturedRenderingState.INSTANCE.getGbufferProjection(),
                optics$renderScale, optics$jitter, renderTargets, optics$lighting);
        }
        BlissPortalParticles.drawPending();
    }

    @Inject(method = "finalizeLevelRendering", at = @At("RETURN"))
    private void optics$publishPortalCaptures(CallbackInfo ci) {
        optics$lighting.finishCaptures();
        if (optics$blissFrame) PortalLoadTrace.end();
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void optics$releaseApertures(CallbackInfo ci) {
        PortalLoadTrace.close();
        optics$mask.beginRiftFrame(null);
        BlissPortalParticles.beginFrame(false);
        optics$lighting.close();
        optics$terrain.close();
        optics$mask.close();
    }
}
