package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalSurface;
import art.arcane.portalforge.api.PortalHistory;
import art.arcane.portalforge.api.PortalPackEffect;
import art.arcane.portalforge.api.PortalOutline;
import art.arcane.portalforge.api.PortalQualityCurve;
import art.arcane.portalforge.api.PortalQualityCurve.Point;
import net.minecraft.resources.ResourceLocation;
import art.arcane.portalforge.api.PortalRenderStyle.*;
import art.arcane.portalforge.api.PortalStyleState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Local edits are rendered through the normal shader bindings until the screen closes. */
final class PortalStyleScreen extends Screen {
    private enum Tab { IMAGE, OUTLINE, REFRESH, EFFECTS }
    private PortalStyleEditorPackets.Reply opened;
    private PortalRenderStyle draft;
    private boolean inherit;
    private WorkshopScreen workshop;

    static void editDraft(WorkshopScreen parent, UUID target, PortalRenderStyle style, boolean inherited, PortalRenderStyle defaults) {
        var state = new PortalStyleState(style, inherited, 0, java.util.Optional.empty(), 0);
        var def = new PortalStyleState(defaults, false, 0, java.util.Optional.empty(), 0);
        var screen = new PortalStyleScreen(new PortalStyleEditorPackets.Reply(UUID.randomUUID(), target,
            PortalStyleEditorPackets.Status.OPEN, state, def));
        screen.workshop = parent;
        Minecraft.getInstance().setScreen(screen);
    }

    @Override
    public void onClose() {
        if (workshop != null) minecraft.setScreen(workshop);
        else super.onClose();
    }

    private boolean pending;
    private boolean conflict;
    private boolean unavailable;
    private enum EffectPage { COLOR, SOFTNESS, INCIDENCE, HAZE, WARP, COATING, HISTORY, PACK }
    private EffectPage effectPage = EffectPage.COLOR;
    private PortalQualityCurve.Size point;
    private Tab tab = Tab.IMAGE;
    private final Map<Integer, String> labels = new LinkedHashMap<>();
    private final Map<String, String> errors = new LinkedHashMap<>();
    private int row, scroll, maxScroll;
    private final java.util.Map<net.minecraft.client.gui.components.AbstractWidget,Integer> body = new java.util.LinkedHashMap<>();
    private Button apply;
    private PortalPair.End original;
    private PortalPair.End attachment;

    static PortalViews.Root previewOpening(PortalViews.Root root) {
        if (!(Minecraft.getInstance().screen instanceof PortalStyleScreen editor)
            || editor.attachment == null || editor.conflict || editor.unavailable) return root;
        if (root.source().id().equals(editor.opened.target()))
            return new PortalViews.Root(editor.attachment, root.mirror() ? editor.attachment : root.target(), root.wispy());
        return root;
    }

    private void pickHost() {
        var game = Minecraft.getInstance();
        if (game.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
            && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
            var pos = hit.getBlockPos();
            var block = game.level.getBlockState(pos).getBlock();
            var host = new art.arcane.portalforge.api.PortalHostFace(
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block), hit.getDirection());
            attachment = PortalPair.End.onFace(original.id(), game.level.dimension().location(), pos, host);
            if (draft.outline().mask() == PortalOutline.Full.INSTANCE)
                change(draft.withOutline(draft.outline().withMask(new PortalOutline.SpriteMasks(
                    ResourceLocation.tryParse("optics_portals:ores")))));
            rebuildWidgets();
        }
    }

    private PortalStyleScreen(PortalStyleEditorPackets.Reply opened) {
        super(Component.literal("Portal style"));
        this.opened = opened;
        load();
    }

    static void receive(PortalStyleEditorPackets.Reply reply) {
        var client = Minecraft.getInstance();
        if (reply.status() == PortalStyleEditorPackets.Status.OPEN) {
            client.setScreen(new PortalStyleScreen(reply));
        } else if (client.screen instanceof PortalStyleScreen screen && screen.opened.editor().equals(reply.editor())) {
            screen.pending = false;
            switch (reply.status()) {
                case SAVED -> {
                    if (reply.target() != null) ClientPortalViews.confirmStyle(reply.target(), reply.state());
                    screen.onClose();
                }
                case CONFLICT -> {
                    screen.opened = reply;
                    screen.conflict = true;
                    screen.rebuildWidgets();
                }
                case UNAVAILABLE -> {
                    screen.unavailable = true;
                    screen.rebuildWidgets();
                }
                default -> {}
            }
        }
    }

    static PortalRenderStyle preview(UUID id, PortalStyleState published) {
        if (Minecraft.getInstance().screen instanceof PortalStyleScreen screen && !screen.unavailable && !screen.conflict) {
            if (id.equals(screen.opened.target()) || (screen.workshop == null && screen.opened.target() == null && published.inherited()))
                return screen.draft;
        }
        return published.style();
    }

    private void load() {
        original = null;
        attachment = null;
        var level = Minecraft.getInstance().level;
        if (level != null && opened.target() != null)
            for (var root : ClientPortalViews.roots(level.dimension().location())) {
                if (root.volume() == null && root.workshop() == null && root.source().id().equals(opened.target())) original = root.source();
            }
        draft = opened.state().style();
        inherit = opened.state().inherited();
        conflict = false;
    }

    private void change(PortalRenderStyle next) {
        draft = next;
        inherit = false;
    }

    @Override
    protected void init() {
        body.clear();
        labels.clear();
        errors.clear();
        int x = 8;
        for (var value : Tab.values()) {
            String label = switch (value) { case IMAGE -> "Image"; case OUTLINE -> "Outline"; case REFRESH -> "Refresh"; case EFFECTS -> "Effects"; };
            var button = button(x, 38, 46, label,
                () -> { tab = value; scroll = 0; rebuildWidgets(); });
            button.active = tab != value;
            x += 47;
        }
        int firstBody = children().size();
        row = 61;
        switch (tab) {
            case IMAGE -> { if (point == null) imageFields(); else curveFields(); }
            case OUTLINE -> outlineFields();
            case REFRESH -> refreshFields();
            case EFFECTS -> effectFields();
        }
        int last = row + (tab == Tab.REFRESH && opened.target()!=null ? 46 : 12);
        for (int i=firstBody; i<children().size(); i++) {
            if (children().get(i) instanceof net.minecraft.client.gui.components.AbstractWidget w) {
                body.put(w,w.getY());
                last = Math.max(last,w.getY()+w.getHeight());
            }
        }
        maxScroll = Math.max(0,last-(height-57));
        scrollTo(scroll);
        button(8, height - 43, 184, conflict ? "Reload server values" : opened.target() == null && workshop == null ? "Use adaptive default" : "Inherit server default",
            () -> {
                if (conflict) load();
                else {
                    inherit = opened.target() != null || workshop != null;
                    draft = inherit ? opened.defaults().style() : PortalRenderStyle.ADAPTIVE;
                }
                rebuildWidgets();
            });
        apply = button(8, height - 22, 89, "Apply", () -> {
            if (workshop != null) {
                workshop.style(draft, inherit);
                onClose();
                return;
            }
            pending = true;
            var edit = new PortalStyleEditorPackets.Apply(opened.editor(), opened.target(),
                opened.state().baseRevision(), opened.defaults().baseRevision(), inherit ? null : draft);
            if (attachment == null) PortalStyleFeed.CHANNEL.sendToServer(edit);
            else PortalViews.HOST_VIEWS.sendToServer(new PortalStyleEditorPackets.Attach(edit, original.save(),
                attachment.opening().dimension(), attachment.opening().origin(), attachment.host().face(), attachment.host().block()));
            updateApply();
        });
        button(101, height - 22, 91, "Cancel", this::onClose);
        updateApply();
    }

    private void scrollTo(int offset) {
        scroll = Math.clamp(offset,0,maxScroll);
        body.forEach((widget,y) -> {
            widget.setY(y-scroll);
            widget.visible = widget.getY()>=59 && widget.getY()+widget.getHeight()<=height-55;
        });
    }

    @Override public boolean mouseScrolled(double x,double y,double delta) {
        if (maxScroll==0 || x>201 || y<38 || y>height-43) return super.mouseScrolled(x,y,delta);
        scrollTo(scroll - (int)Math.copySign(20,delta));
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if (maxScroll>0 && (key==org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP || key==org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN)) {
            scrollTo(scroll+(key==org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN ? 60 : -60)); return true;
        }
        return super.keyPressed(key,scan,modifiers);
    }

    private void updateApply() {
        if (apply != null) apply.active = errors.isEmpty() && !pending && !conflict && !unavailable
            && (attachment != null || !opened.state().style().equals(draft) || inherit != opened.state().inherited());
    }

    private void imageFields() {
        boolean grid = draft.sampling() instanceof Grid;
        boolean fixed = draft.sampling() instanceof Density;
        choice("Sampling", grid ? "UV grid" : fixed ? "Fixed" : "Coverage", () -> {
            if (grid) change(draft.withSampling(Automatic.COVERAGE));
            else change(draft.withSampling(fixed ? new Grid(48, 64) : new Density(1)));
        });
        if (draft.sampling() instanceof Grid size) {
            field("Columns", "" + size.columns(), v -> change(draft.withSampling(new Grid(Integer.parseInt(v), ((Grid) draft.sampling()).rows()))));
            field("Rows", "" + size.rows(), v -> change(draft.withSampling(new Grid(((Grid) draft.sampling()).columns(), Integer.parseInt(v)))));
        } else if (draft.sampling() instanceof Density density)
            field("Density", "" + density.scale(), v -> change(draft.withSampling(new Density(Float.parseFloat(v)))));
        choice("Filter", switch (draft.filter()) { case NEAREST -> "Nearest"; case FILTERED -> "Filtered"; case GAUSSIAN -> "Gaussian blur"; },
            () -> change(draft.withFilter(Filter.values()[(draft.filter().ordinal()+1) % Filter.values().length])));
        button(8, row, 184, "Edit coverage curve", () -> { point = PortalQualityCurve.Size.SMALL; rebuildWidgets(); });
    }

    private void outlineFields() {
        var outline = draft.outline();
        boolean stepped = outline.steps().isPresent();
        choice("Edge", stepped ? "Stepped" : "Smooth", () -> change(draft.withOutline(stepped
            ? outline.smoothEdges() : outline.withSteps(16, 16))));
        if (stepped) {
            var grid = outline.steps().orElseThrow();
            field("Edge grid", grid.columns() + "x" + grid.rows(), text -> {
                int[] size = dimensions(text);
                change(draft.withOutline(draft.outline().withSteps(size[0], size[1])));
            });
        }
        var mask = outline.mask();
        String kind = mask instanceof PortalOutline.SpriteMasks ? "By sprite" : mask instanceof PortalOutline.Bits ? "Bit grid" : mask instanceof PortalOutline.Texture ? "Texture" : "None";
        choice("Mask", kind, () -> {
            PortalOutline.Mask next = mask == PortalOutline.Full.INSTANCE
                ? new PortalOutline.Texture(new ResourceLocation(OpticsPortals.ID, "diamond_ore"))
                : mask instanceof PortalOutline.Texture ? new PortalOutline.SpriteMasks(ResourceLocation.tryParse("optics_portals:ores"))
                : mask instanceof PortalOutline.SpriteMasks ? new PortalOutline.Bits(4, 4, "90606090") : PortalOutline.Full.INSTANCE;
            change(draft.withOutline(draft.outline().withMask(next)));
        });
        if (mask instanceof PortalOutline.Texture texture)
            field("Asset ID", texture.id().toString(), text -> {
                var id = ResourceLocation.tryParse(text);
                if (id == null || id.getPath().isEmpty()) throw new IllegalArgumentException();
                change(draft.withOutline(draft.outline().withMask(new PortalOutline.Texture(id))));
            });
        if (mask instanceof PortalOutline.SpriteMasks sprites)
            field("Directory", sprites.directory().toString(), text -> {
                var id = ResourceLocation.tryParse(text);
                if (id == null || id.getPath().isEmpty()) throw new IllegalArgumentException();
                change(draft.withOutline(draft.outline().withMask(new PortalOutline.SpriteMasks(id))));
            });
        if (mask instanceof PortalOutline.Bits bits)
            field("Grid and hex", bits.width() + "x" + bits.height() + ":" + bits.hex(), text -> {
                int colon = text.indexOf(':');
                if (colon < 0) throw new IllegalArgumentException();
                int[] size = dimensions(text.substring(0, colon));
                change(draft.withOutline(draft.outline().withMask(new PortalOutline.Bits(size[0], size[1], text.substring(colon + 1)))));
            });
        if (workshop == null && original != null && minecraft.getConnection() != null
            && PortalViews.HOST_VIEWS.isRemotePresent(minecraft.getConnection().getConnection())) {
            var pick = button(8, row, 184, attachment == null ? "Attach to targeted block face" : "Undo face attachment",
                () -> {
                    if (attachment == null) pickHost();
                    else { attachment = null; rebuildWidgets(); }
                });
            pick.active = attachment != null || minecraft.hitResult != null
                && minecraft.hitResult.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK;
        }
    }

    private static int[] dimensions(String text) {
        var values = text.split("x", -1);
        if (values.length != 2) throw new IllegalArgumentException();
        return new int[]{Integer.parseInt(values[0]), Integer.parseInt(values[1])};
    }

    private void refreshFields() {
        boolean tiled = draft.outline().classification() == PortalOutline.Classification.TILES;
        choice("Ownership", tiled ? "Tiles" : "Exact", () -> change(draft.withOutline(draft.outline().withClassification(
            tiled ? PortalOutline.Classification.EXACT : PortalOutline.Classification.TILES))));
        var cadence = draft.cadence();
        String name = cadence == Rate.COVERAGE ? "Coverage" : cadence == Rate.EVERY_FRAME ? "Every frame"
            : cadence instanceof MaxFps ? "FPS cap" : "Frame ratio";
        choice("Cadence", name, () -> change(draft.withCadence(
            cadence == Rate.COVERAGE ? Rate.EVERY_FRAME : cadence == Rate.EVERY_FRAME ? new MaxFps(30)
                : cadence instanceof MaxFps ? new FrameRatio(0.5F) : Rate.COVERAGE)));
        if (cadence instanceof MaxFps fps)
            field("Average FPS", "" + fps.hz(), v -> change(draft.withCadence(new MaxFps(Float.parseFloat(v)))));
        if (cadence instanceof FrameRatio ratio)
            field("Frame ratio", "" + ratio.ratio(), v -> change(draft.withCadence(new FrameRatio(Float.parseFloat(v)))));
        boolean locked = draft.hold() == Hold.SURFACE_LOCKED;
        choice("Held image", locked ? "Surface-locked" : "Reprojected",
            () -> change(draft.withHold(locked ? Hold.DEPTH_REPROJECTED : Hold.SURFACE_LOCKED)));
    }

    private void curveFields() {
        var curve = draft.qualityCurve();
        choice("Footprint", switch (point) { case SMALL -> "Small"; case MEDIUM -> "Medium"; case LARGE -> "Large"; },
            () -> point = switch (point) { case SMALL -> PortalQualityCurve.Size.MEDIUM; case MEDIUM -> PortalQualityCurve.Size.LARGE; case LARGE -> PortalQualityCurve.Size.SMALL; });
        var v = curve.point(point);
        number("Screen %", v.coverage() * 100, x -> editPoint(q -> new Point(x / 100, q.density(), q.ratio(), q.blur())));
        number("Density", v.density(), x -> editPoint(q -> new Point(q.coverage(), x, q.ratio(), q.blur())));
        number("Frame ratio", v.ratio(), x -> editPoint(q -> new Point(q.coverage(), q.density(), x, q.blur())));
        number("Blur (px)", v.blur(), x -> editPoint(q -> new Point(q.coverage(), q.density(), q.ratio(), x)));
        button(8, row, 184, "Back to image", () -> { point = null; rebuildWidgets(); });
    }

    private void editPoint(java.util.function.UnaryOperator<Point> edit) {
        var curve = draft.qualityCurve();
        change(draft.withQualityCurve(curve.withPoint(point, edit.apply(curve.point(point)))));
    }

    private void number(String label, float value, Consumer<Float> edit) {
        field(label, Float.toString(value), text -> edit.accept(Float.parseFloat(text)));
    }

    private void effectFields() {
        choice("Effect", switch (effectPage) { case COLOR -> "Color"; case SOFTNESS -> "Softness"; case INCIDENCE -> "Angle quality"; case HAZE -> "Haze"; case WARP -> "Warp"; case COATING -> "Coating"; case HISTORY -> "History"; case PACK -> "Pack shader"; },
            () -> effectPage = switch (effectPage) { case COLOR -> EffectPage.SOFTNESS; case SOFTNESS -> EffectPage.INCIDENCE; case INCIDENCE -> EffectPage.HAZE; case HAZE -> EffectPage.WARP; case WARP -> EffectPage.COATING; case COATING -> EffectPage.HISTORY; case HISTORY -> EffectPage.PACK; case PACK -> EffectPage.COLOR; });
        var fx = draft.imageEffects();
        switch (effectPage) {
            case COLOR -> gradeFields();
            case SOFTNESS -> {
                number("Blur (px)", fx.blur(), x -> change(draft.withImageEffects(draft.imageEffects().withBlur(x))));
                number("Start angle", fx.grazingStart(), x -> change(draft.withImageEffects(draft.imageEffects().withGrazing(x, draft.imageEffects().grazingEnd(), draft.imageEffects().grazingBlur()))));
                number("End angle", fx.grazingEnd(), x -> change(draft.withImageEffects(draft.imageEffects().withGrazing(draft.imageEffects().grazingStart(), x, draft.imageEffects().grazingBlur()))));
                number("Grazing blur", fx.grazingBlur(), x -> change(draft.withImageEffects(draft.imageEffects().withGrazing(draft.imageEffects().grazingStart(), draft.imageEffects().grazingEnd(), x))));
            }
            case INCIDENCE -> {
                var a = draft.qualityCurve().grazing();
                number("Start angle",a.start(),v -> grazing(v,null,null,null));
                number("End angle",a.end(),v -> grazing(null,v,null,null));
                number("Density ×",a.density(),v -> grazing(null,null,v,null));
                number("Cadence ×",a.cadence(),v -> grazing(null,null,null,v));
            }
            case HAZE -> {
                field("Haze RGB", "%06x".formatted(fx.hazeRgb()), x -> change(draft.withImageEffects(draft.imageEffects().withHaze(PortalStyleCommands.rgb(x), draft.imageEffects().haze()))));
                number("Strength", fx.haze(), x -> change(draft.withImageEffects(draft.imageEffects().withHaze(draft.imageEffects().hazeRgb(), x))));
            }
            case PACK -> {
                var effect = draft.packEffect();
                field("Effect ID", effect.id().toString(), text -> {
                    var id = ResourceLocation.tryParse(text);
                    if (id == null || id.getPath().isEmpty()) throw new IllegalArgumentException();
                    var v = draft.packEffect();
                    change(draft.withPackEffect(new PortalPackEffect(id, v.x(), v.y(), v.z(), v.w())));
                });
                field("X Y Z W", effect.x() + " " + effect.y() + " " + effect.z() + " " + effect.w(), text -> {
                    var values = text.trim().split("\\s+");
                    if (values.length != 4) throw new IllegalArgumentException();
                    change(draft.withPackEffect(new PortalPackEffect(draft.packEffect().id(), Float.parseFloat(values[0]),
                        Float.parseFloat(values[1]), Float.parseFloat(values[2]), Float.parseFloat(values[3]))));
                });
            }
            case COATING -> coatingFields();
            case HISTORY -> {
                var h = draft.history();
                choice("Blending", h.automatic() ? "Automatic" : "Custom",
                    () -> change(draft.withHistory(h.automatic() ? PortalHistory.NONE : PortalHistory.AUTO)));
                number("Fade (s)", h.automatic() ? h.resolved(draft,true).fadeSeconds() : h.fadeSeconds(), x -> change(draft.withHistory(new PortalHistory(x, draft.history().trailHalfLife(), draft.history().shutter()))));
                number("Half-life (s)", h.trailHalfLife(), x -> change(draft.withHistory(new PortalHistory(draft.history().fadeSeconds(), x, draft.history().shutter()))));
                number("Shutter", h.shutter(), x -> change(draft.withHistory(new PortalHistory(draft.history().fadeSeconds(), draft.history().trailHalfLife(), x))));
            }
            case WARP -> {
                number("Warp (px)", fx.warp(), x -> change(draft.withImageEffects(draft.imageEffects().withWarp(x, draft.imageEffects().instabilityWarp(), draft.imageEffects().warpHz()))));
                number("Unstable (px)", fx.instabilityWarp(), x -> change(draft.withImageEffects(draft.imageEffects().withWarp(draft.imageEffects().warp(), x, draft.imageEffects().warpHz()))));
                number("Speed (Hz)", fx.warpHz(), x -> change(draft.withImageEffects(draft.imageEffects().withWarp(draft.imageEffects().warp(), draft.imageEffects().instabilityWarp(), x))));
            }
        }
    }

    private void grazing(Float start,Float end,Float density,Float cadence) {
        var q = draft.qualityCurve();
        var a = q.grazing();
        change(draft.withQualityCurve(q.withGrazing(new PortalQualityCurve.Grazing(start == null ? a.start() : start,
            end == null ? a.end() : end, density == null ? a.density() : density, cadence == null ? a.cadence() : cadence))));
    }

    private void coatingFields() {
        var s = draft.surface();
        number("Reflection", s.strength(), x -> surface(x, null, null, null, null));
        number("Roughness", s.roughness(), x -> surface(null, x, null, null, null));
        number("Fresnel", s.fresnel(), x -> surface(null, null, x, null, null));
        field("Miss RGB", "%06x".formatted(s.fallbackRgb()), x -> surface(null, null, null, PortalStyleCommands.rgb(x), null));
        choice("Blend", s.blend().name(), () -> {
            var modes = PortalSurface.Blend.values();
            surface(null, null, null, null, modes[(s.blend().ordinal() + 1) % modes.length]);
        });
    }

    private void surface(Float strength, Float roughness, Float fresnel, Integer rgb, PortalSurface.Blend mode) {
        var s = draft.surface();
        change(draft.withSurface(new PortalSurface(strength == null ? s.strength() : strength,
            roughness == null ? s.roughness() : roughness, fresnel == null ? s.fresnel() : fresnel,
            rgb == null ? s.fallbackRgb() : rgb, mode == null ? s.blend() : mode)));
    }

    private void gradeFields() {
        field("Tint RGB", "%06x".formatted(draft.grade().rgb()), v -> {
            if (!v.matches("[0-9a-fA-F]{6}")) throw new IllegalArgumentException();
            change(draft.withGrade(new Grade(Integer.parseInt(v, 16), draft.grade().desaturation(), draft.grade().exposure())));
        });
        field("Desaturation", "" + draft.grade().desaturation(), v ->
            change(draft.withGrade(new Grade(draft.grade().rgb(), Float.parseFloat(v), draft.grade().exposure()))));
        field("Exposure EV", "" + draft.grade().exposure(), v ->
            change(draft.withGrade(new Grade(draft.grade().rgb(), draft.grade().desaturation(), Float.parseFloat(v)))));
    }

    private void field(String label, String initial, Consumer<String> update) {
        var box = new EditBox(font, 87, row + 1, 103, 16, Component.literal(label));
        box.setMaxLength(label.equals("Grid and hex") ? 4104 : 256);
        box.setValue(initial);
        box.setResponder(v -> {
            try {
                update.accept(v);
                errors.remove(label);
            } catch (IllegalArgumentException e) {
                errors.put(label, "Invalid " + label);
            }
            updateApply();
        });
        labels.put(row + 5, label);
        addRenderableWidget(box);
        row += 20;
    }

    private void choice(String label, String name, Runnable next) {
        labels.put(row + 5, label);
        button(86, row, 106, name, () -> { next.run(); rebuildWidgets(); });
        row += 20;
    }

    private Button button(int x, int y, int w, String label, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label), b -> action.run()).bounds(x, y, w, 18).build());
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float tick) {
        g.fill(0, 0, 201, height, 0xe61e1e20);
        g.drawString(font, title, 8, 4, 0xffffff);
        String id = workshop != null ? workshop.objectName() : opened.target() == null ? "Server defaults" : opened.target().toString();
        g.drawString(font, font.plainSubstrByWidth(id, 185), 8, 16, 0xd0d0d0);
        g.drawString(font, inherit ? "Inherited" : "Custom", 8, 27, 0xa0a0a0);
        var measured = opened.target() == null ? null : BlissPortalLighting.effective(opened.target());
        if (measured != null) {
            g.drawString(font, "%.2f%% screen".formatted(100 * measured.coverage()), 100, 27, 0xbec8db);
            if (tab == Tab.REFRESH) {
                g.enableScissor(0,58,201,height-55);
                g.drawString(font, "%s · depth %d".formatted(measured.mode(), measured.depth()), 8, row-scroll + 2, 0xd0d0d0);
                g.drawString(font, "%d×%d · %.0f%% density".formatted(measured.width(), measured.height(), 100 * measured.density()), 8, row-scroll + 13, 0xd0d0d0);
                String rate = measured.hz() > 0 ? "%.1f Hz".formatted(measured.hz()) : "Per presentation";
                g.drawString(font, "%s · %.0f ms old".formatted(rate, 1000 * measured.age()), 8, row-scroll + 24, 0xd0d0d0);
                g.drawString(font, "%,.0f KiB cached".formatted(measured.bytes() / 1024.0), 8, row-scroll + 35, 0xd0d0d0);
                g.disableScissor();
            }
        }
        g.enableScissor(0,58,201,height-55);
        labels.forEach((y, text) -> { if(y-scroll>=64 && y-scroll+13<=height-55) g.drawString(font,text,8,y-scroll,0xffffff); });
        if (tab == Tab.EFFECTS && opened.target() != null) {
            var state = ClientPortalViews.style(opened.target());
            state.instability().ifPresent(signal -> g.drawString(font, font.plainSubstrByWidth(
                "%s  %.2f".formatted(signal.controller(), signal.at(ClientPortalViews.animationTime())), 184), 8, row-scroll + 3, 0xd0d0d0));
        }
        g.disableScissor();
        if (maxScroll>0) {
            int rail=height-115;
            int thumb=Math.max(10,rail*rail/(rail+maxScroll));
            int start=59+scroll*(rail-thumb)/maxScroll;
            g.fill(196,start,199,start+thumb,0xffb7a677);
        }
        String status = unavailable ? "Portal unavailable or access revoked" : conflict ? "Style changed on server" :
            pending ? "Saving…" : errors.values().stream().findFirst().orElse("");
        g.drawString(font, status, 8, height - 54, 0xffc796);
        super.render(g, mouseX, mouseY, tick);
    }
}
