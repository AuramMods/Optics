package art.arcane.portalforge;

import art.arcane.portalforge.api.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.UUID;

/** Wand creation and management use the same form. The shape preview and base appearance are drafts until Save. */
final class WorkshopScreen extends Screen {
    private final UUID token, id;
    private final PortalRenderStyle defaults;
    private final ListTag choices;
    private final UUID peer;
    private final String peerName;
    private final boolean cameraPlaced, canFlip;
    private PortalRenderStyle style;
    private boolean inherited, traversal, pending, linking;
    private int page;
    private PortalBlueprint blueprint;
    private AuthoredPortal.Kind kind;
    private String name;
    private final String savedName;
    private String amplitude, speed;
    private PortalEdge previewEdge = PortalEdge.WISPY;
    private String error = "";
    private double yaw = -0.48, pitch = -0.32;
    private BlueprintPreview preview;
    private Button save;
    private int left, top, formWidth, previewWidth, panelWidth, panelHeight;

    WorkshopScreen(UUID token, CompoundTag data) {
        super(Component.literal(data.hasUUID("id") ? "Portal controls" : "Create a portal"));
        this.token = token;
        id = data.hasUUID("id") ? data.getUUID("id") : null;
        blueprint = WorkshopCodec.blueprint(data);
        kind = id == null ? AuthoredPortal.Kind.PORTAL : AuthoredPortal.Kind.valueOf(data.getString("kind"));
        name = id == null ? "New portal" : data.getString("name");
        savedName = name;
        traversal = id == null || data.getBoolean("traversal");
        amplitude = Float.toString(id == null ? PortalEdge.DEFAULT_AMPLITUDE : data.getFloat("amplitude"));
        speed = Float.toString(id == null ? PortalEdge.DEFAULT_SPEED : data.getFloat("speed"));
        defaults = PortalStyleCodec.read(data.getCompound("defaults"));
        style = PortalStyleCodec.read(data.getCompound("style"));
        inherited = data.getBoolean("inherit");
        choices = data.getList("choices",Tag.TAG_COMPOUND);
        peer = data.hasUUID("peer") ? data.getUUID("peer") : null;
        canFlip = data.getBoolean("canFlip");
        String linked = "";
        for (var choice : choices) {
            var row=(CompoundTag)choice;
            if (row.getUUID("id").equals(peer)) { linked=row.getString("name"); break; }
        }
        peerName = linked;
        cameraPlaced = data.contains("camera");
        updateEdge();
        rebuildPreview();
    }

    static void receive(PortalWorkshop.Reply reply) {
        var mc = Minecraft.getInstance();
        var data = reply.data();
        if (reply.open()) mc.setScreen(new WorkshopScreen(reply.token(),data));
        else if (mc.screen instanceof WorkshopScreen screen && screen.token.equals(reply.token())) {
            screen.pending = false;
            if (data.getBoolean("done")) { mc.setScreen(null); return; }
            if (data.contains("error")) screen.error = data.getString("error");
            else {
                screen.blueprint = data.getBoolean("flipped") ? screen.blueprint.flipped() : WorkshopCodec.blueprint(data);
                screen.rebuildPreview();
                screen.error = "";
            }
            screen.rebuildWidgets();
        }
    }

    String objectName() { return name; }
    void style(PortalRenderStyle next, boolean inherit) { style = next; inherited = inherit; }
    private boolean liveControls() { return peer != null && !linking; }

    @Override
    protected void init() {
        boolean live = liveControls();
        panelWidth = live ? Math.min(176, width / 2 - 6) : Math.min(width - 10, 420);
        panelHeight = Math.min(height - 4, 216);
        left = live ? 4 : (width-panelWidth)/2; top = (height-panelHeight)/2;
        formWidth = live ? panelWidth - 16 : Math.min(200, panelWidth * 55 / 100);
        previewWidth = live ? 0 : panelWidth - formWidth - 24;
        if (linking) { linkButtons(); return; }
        int x = left + 8, y = top + 25, half = (formWidth-4)/2;
        var field = text(x + 32,y,formWidth-32,"Name",name,64);
        field.setResponder(v -> { name = v; validity(); });
        int row = y + 22;
        if (!live) {
            int typeWidth = Math.min(half, 56);
            var type = button(x,row,typeWidth,title(kind),() -> {
                kind = AuthoredPortal.Kind.values()[(kind.ordinal()+1)%AuthoredPortal.Kind.values().length];
                rebuildWidgets();
            });
            type.active = id == null;
            button(x+typeWidth+4,row,formWidth-typeWidth-4,title(blueprint.shape()),() -> requestPreview(
                PortalBlueprint.Shape.values()[(blueprint.shape().ordinal()+1)%PortalBlueprint.Shape.values().length],blueprint.front())).active = id == null && !pending;
            row += 22;
        }
        if (canFlip) {
            var front = blueprint.front();
            var flip = button(x,row,formWidth,"Flip " + title(front) + " → " + title(front.getOpposite()),
                () -> request(PortalWorkshop.Action.FLIP,new CompoundTag()));
            flip.active = !pending;
            flip.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Flips immediately. Flip again to undo.")));
        } else {
            button(x,row,formWidth,"Front · " + title(blueprint.front()),this::cycleFront).active = id == null && !pending;
        }
        row += 22;
        button(x,row,formWidth,"Appearance…",() -> PortalStyleScreen.editDraft(this,id,style,inherited,defaults)).active = !pending;
        row += 22;
        text(x+36,row,Math.max(26, half-36),"Wisp width",amplitude,8).setResponder(v -> { amplitude=v; updateEdge(); validity(); });
        text(x+half+38,row,Math.max(26,formWidth-half-38),"Wisp speed",speed,8).setResponder(v -> { speed=v; updateEdge(); validity(); });
        row += 21;
        if (kind == AuthoredPortal.Kind.PORTAL) {
            button(x,row,formWidth, traversal ? "☑  Allow traversal" : "☐  Allow traversal",() -> { traversal=!traversal; rebuildWidgets(); });
            if (id != null) button(x,row+21,formWidth,"Link to…",() -> { linking=true; rebuildWidgets(); }).active = !pending;
        } else if (id != null && kind == AuthoredPortal.Kind.VIEWER)
            button(x,row,formWidth,"Recover camera",() -> request(PortalWorkshop.Action.CAMERA,new CompoundTag()));
        int bottom = top + panelHeight - 25;
        if (id != null) {
            int w = live ? half : Math.min(72, (panelWidth - 170) / 2);
            int actions = live ? row + 42 : bottom;
            button(x,actions,w,"Pick Up",() -> request(PortalWorkshop.Action.PICK_UP,new CompoundTag())).active = !pending;
            button(x+w+4,actions,w,"Destroy…",() -> minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(confirm -> {
                minecraft.setScreen(this);
                if (confirm) request(PortalWorkshop.Action.DELETE,new CompoundTag());
            }, Component.literal("Destroy " + savedName + "?"), Component.literal("This removes the opening and its link.")))).active =
                !pending && minecraft.getConnection() != null && PortalCameraDemand.CHANNEL.isRemotePresent(minecraft.getConnection().getConnection());
        }
        int saveLeft = live ? x : left+panelWidth-155;
        int saveWidth = live ? half : 72;
        save = button(saveLeft,bottom,saveWidth,id == null ? "Create" : "Apply",this::save);
        button(saveLeft+saveWidth+4,bottom,saveWidth,"Cancel",this::onClose);
        validity();
    }

    private void cycleFront() {
        var axes = Direction.values();
        int index = blueprint.front().ordinal();
        Direction next;
        do { next = axes[++index % axes.length]; }
        while (blueprint.planar() && next.getAxis().choose(blueprint.markers().sizeX(), blueprint.markers().sizeY(), blueprint.markers().sizeZ()) != 1);
        requestPreview(blueprint.shape(),next);
    }

    private void linkButtons() {
        int x = left+8, y=top+27;
        int perPage = Math.max(1,(panelHeight-79)/24);
        page = Math.max(0,Math.min(page,(choices.size()-1)/perPage));
        for (int i=page*perPage; i<choices.size() && i<(page+1)*perPage; i++) {
            var choice = choices.getCompound(i);
            String label = choice.getString("name")+" · "+choice.getString("location");
            var item = button(x,y,panelWidth-16,font.plainSubstrByWidth(label,panelWidth-28),() ->
                request(PortalWorkshop.Action.LINK,choice));
            item.active = !pending;
            item.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(label)));
            y += 24;
        }
        int bottom = top+panelHeight-25;
        button(x,bottom,27,"‹",() -> { page--; rebuildWidgets(); }).active=page>0;
        button(x+29,bottom,27,"›",() -> { page++; rebuildWidgets(); }).active=(page+1)*perPage<choices.size();
        if (peer != null) button(x+60,bottom,72,"Unlink",() -> request(PortalWorkshop.Action.LINK,new CompoundTag()));
        button(left+panelWidth-80,bottom,72,"Back",() -> { linking=false; rebuildWidgets(); });
    }

    private EditBox text(int x,int y,int w,String label,String value,int limit) {
        var edit = new EditBox(font,x,y+1,w,16,Component.literal(label));
        edit.setMaxLength(limit); edit.setValue(value); return addRenderableWidget(edit);
    }

    private Button button(int x,int y,int w,String label,Runnable click) {
        return addRenderableWidget(Button.builder(Component.literal(label),b -> click.run()).bounds(x,y,w,18).build());
    }

    private static String title(Enum<?> value) {
        if (value == PortalBlueprint.Shape.SMOOTH_VOLUMETRIC) return "Smooth Volumetric";
        var s = value.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(s.charAt(0))+s.substring(1);
    }

    private void validity() {
        if (save == null) return;
        try {
            new PortalEdge(Float.parseFloat(amplitude),Float.parseFloat(speed));
            save.active = !name.isBlank() && !pending;
        } catch (IllegalArgumentException e) { save.active=false; }
    }

    private void save() {
        var d = new CompoundTag();
        d.putString("name",name); d.putString("kind",kind.name());
        d.putBoolean("traversal",kind == AuthoredPortal.Kind.PORTAL && traversal);
        d.putFloat("amplitude",Float.parseFloat(amplitude)); d.putFloat("speed",Float.parseFloat(speed));
        if (!inherited) d.put("style",PortalStyleCodec.write(style));
        request(PortalWorkshop.Action.SAVE,d);
    }

    private void requestPreview(PortalBlueprint.Shape shape,Direction face) {
        var d = new CompoundTag(); d.putString("shape",shape.name()); d.putString("front",face.name());
        request(PortalWorkshop.Action.PREVIEW,d);
    }

    private void request(PortalWorkshop.Action action,CompoundTag data) {
        if (pending) return;
        pending = action != PortalWorkshop.Action.CAMERA;
        error = "";
        PortalWorkshop.submit(new PortalWorkshop.Request(token,action,data));
        rebuildWidgets();
    }

    @Override public void onClose() {
        PortalWorkshop.submit(new PortalWorkshop.Request(token,PortalWorkshop.Action.CANCEL,new CompoundTag()));
        super.onClose();
    }

    @Override public boolean isPauseScreen() { return false; }

    private void updateEdge() {
        try { previewEdge = new PortalEdge(Float.parseFloat(amplitude), Float.parseFloat(speed)); }
        catch (IllegalArgumentException ignored) { /* Keep the last valid draft while typing. */ }
    }

    private void rebuildPreview() {
        if (peer != null) return;
        if (preview != null) preview.close();
        preview = new BlueprintPreview(blueprint, (id == null ? token : id).hashCode());
    }

    @Override public void removed() {
        if (preview != null) preview.close();
        super.removed();
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if (!linking && preview != null && button==0 && x>left+formWidth+12 && x<left+panelWidth-5 && y>top+21 && y<top+panelHeight-58) {
            yaw += dx*0.025; pitch = Math.max(-1.55,Math.min(1.55,pitch+dy*0.025));
            return true;
        }
        return super.mouseDragged(x,y,button,dx,dy);
    }

    @Override public void render(GuiGraphics g,int mx,int my,float tick) {
        boolean live = liveControls();
        if (!live) renderBackground(g);
        g.fill(left,top,left+panelWidth,top+panelHeight,0xf1232529);
        int x=left+8, y=top+25, px=left+formWidth+14;
        String heading = live ? "Linked to " + peerName : linking ? "Link "+name : title.getString();
        g.drawString(font,font.plainSubstrByWidth(heading,panelWidth-16),x,top+8,0xffda94);
        if (!linking) {
            g.drawString(font,"Name",x,y+5,0xffffff);
            int wispY = y + (live ? 71 : 93);
            g.drawString(font,"Wisps",x,wispY,0xe5e2de);
            g.drawString(font,"Speed",x+(formWidth-4)/2+4,wispY,0xe5e2de);
        }
        if (live) {
            g.drawString(font,canFlip ? "Flips save immediately" : title(blueprint.shape()),x,top+176,0xbdbbb6);
        } else if (!linking) {
            var v = blueprint.markers();
            g.fill(px,top+24,px+previewWidth,top+panelHeight-73,0xff17191b);
            preview.draw(g,px+6,top+30,previewWidth-12,panelHeight-109, yaw, pitch, previewEdge);
            g.drawString(font,v.sizeX()+" × "+v.sizeY()+" × "+v.sizeZ()+" · "+v.cellCount()+" markers",px,top+panelHeight-70,0xdbd9d5);
            String status = switch (kind) {
                case PORTAL -> "Unlinked";
                case MIRROR -> "Mirror";
                case VIEWER -> cameraPlaced ? "Camera placed" : "Awaiting camera";
            };
            g.drawString(font,font.plainSubstrByWidth(status,previewWidth),px,top+panelHeight-57,0xffda94);
            if (id==null) g.drawString(font,"Create consumes markers",x,top+panelHeight-17,0xbdbbb6);
        } else if (choices.isEmpty()) g.drawString(font,"Create another Portal to link it here.",x,y+4,0xe4e1dc);
        if (!error.isEmpty()) {
            int errorLeft = live ? left + panelWidth + 6 : x;
            int errorWidth = live ? width - errorLeft - 6 : panelWidth - 16;
            int errorTop = top + panelHeight - 49;
            if (live) {
                int errorHeight = font.wordWrapHeight(error,errorWidth);
                errorTop = Math.min(errorTop,height - errorHeight - 6);
                g.fill(errorLeft-3,errorTop-3,width-3,errorTop+errorHeight+3,0xf1232529);
            }
            g.drawWordWrap(font,Component.literal(error),errorLeft,errorTop,errorWidth,0xffb595);
        }
        super.render(g,mx,my,tick);
    }
}
