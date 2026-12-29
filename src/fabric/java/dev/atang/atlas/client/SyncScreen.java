package dev.atang.atlas.client;

import dev.atang.atlas.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.Locale;

public final class SyncScreen extends Screen {
    private static final int DIM = 0xffa5b6bd, TEXT = 0xffeef7f5, ACCENT = 0xff69e1bb, ALERT = 0xffffae83;
    private final Screen parent;
    private final TransferClient transfer;
    private final Scope view, selection;
    private final Button[] tabs = new Button[3];
    private final EditBox[] fields = new EditBox[4];
    private final String[] values = new String[4];
    private Button viewport, last, start, back, layer;
    private int mode, left, y, w;

    public SyncScreen(Screen parent, TransferClient transfer, Scope view, Scope selection) {
        super(t("title"));
        this.parent = parent;
        this.transfer = transfer;
        this.view = view;
        this.selection = selection != null && view.dimension().equals(selection.dimension()) ? selection : null;
        Scope running = transfer.active() ? transfer.scope() : null;
        if (running != null) mode = running.mode();
        fill(running != null && mode == Scope.RECT ? running : this.selection == null ? view : this.selection);
    }
    private static Component t(String key,Object... values) { return Component.translatable("atlas."+key,values); }
    private void fill(Scope s) {
        int[] coords = {s.x0(),s.z0(),s.x1(),s.z1()};
        for (int i=0;i<4;i++) {
            values[i] = Integer.toString(coords[i]);
            if (fields[i]!=null) fields[i].setValue(values[i]);
        }
    }
    private Button button(String key, int x, int offset, int size, Runnable action) {
        return addRenderableWidget(Button.builder(t(key),b -> action.run()).bounds(left+x,y+offset,size,18).build());
    }

    @Override protected void init() {
        w = Math.min(336,width-28);
        left = (width-w)/2;
        y = (height-218)/2;
        int third = (w-6)/3;
        for (int i=0;i<3;i++) {
            int n=i;
            tabs[i] = button("scope"+i,i*(third+3),31,i==2?w-2*(third+3):third,() -> {mode=n; update();});
        }
        int part=(w-12)/4;
        for (int i=0;i<4;i++) {
            final int index=i;
            EditBox box = new EditBox(font,left+1+i*(part+4),y+64,part-2,15,Component.literal(axis(i)));
            box.setMaxLength(9);
            box.setValue(values[i]);
            box.setResponder(s -> values[index]=s);
            fields[i] = addRenderableWidget(box);
        }
        viewport = button("view",0,85,third,() -> fill(view));
        last = button("selection",third+3,85,third,() -> { if (selection!=null) fill(selection); });
        if (selection!=null) last.setTooltip(Tooltip.create(t("picktip")));
        layer = button("layer0",2*(third+3),85,w-2*(third+3),() -> {
            AtlasClient.layer = (AtlasClient.layer+1)%3;
            layer.setMessage(t("layer"+AtlasClient.layer));
        });
        layer.setMessage(t("layer"+AtlasClient.layer));
        layer.setTooltip(Tooltip.create(t("layertip")));
        start = button("start",0,192,w/2-2,() -> {
            if (transfer.active()) transfer.cancel();
            else {
                Scope scope = selected();
                if (scope != null) transfer.request(scope);
            }
            update();
        });
        back = button("back",w/2+2,192,w-w/2-2,this::onClose);
        update();
    }
    private static String axis(int i) { return new String[]{"X1","Z1","X2","Z2"}[i]; }
    private Scope selected() {
        if (mode != Scope.RECT) return new Scope(mode,view.dimension(),0,0,0,0);
        try {
            int a=Integer.parseInt(values[0]), b=Integer.parseInt(values[1]);
            int c=Integer.parseInt(values[2]), d=Integer.parseInt(values[3]);
            return new Scope(mode,view.dimension(),Math.min(a,c),Math.min(b,d),Math.max(a,c),Math.max(b,d));
        } catch (IllegalArgumentException e) { return null; }
    }
    private void update() {
        boolean active=transfer.active(), edit=mode==Scope.RECT && !active;
        for (int i=0;i<tabs.length;i++) tabs[i].active=!active && mode!=i;
        for (EditBox box:fields) { box.visible=mode==Scope.RECT; box.setEditable(edit); }
        viewport.active=edit;
        last.active=edit && selection!=null;
        start.active=active || (selected()!=null && transfer.permitted());
        start.setMessage(t(active?"cancel":"start"));
        back.setMessage(t(active?"background":"back"));
    }
    @Override public void tick() {
        if (AtlasClient.transfer!=transfer) { minecraft.gui.setScreen(null); return; }
        update();
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() {
        // A paused integrated server cannot advance its bandwidth scheduler.
        minecraft.gui.setScreen(transfer.active() && minecraft.getSingleplayerServer()!=null ? null : parent);
    }

    private void line(GuiGraphicsExtractor g,Component text,int offset,int color,int max) {
        String content=text.getString();
        if (font.width(content)>max) content=font.plainSubstrByWidth(content,max-8)+"…";
        g.text(font,content,left,y+offset,color,false);
    }
    private void right(GuiGraphicsExtractor g,String value,int offset,int color) {
        g.text(font,value,left+w-font.width(value),y+offset,color,false);
    }
    private Component status() {
        return switch (transfer.state()) {
            case OFFLINE -> t("offline");
            case READY -> t(transfer.permitted() ? "ready" : "err1");
            case WAIT -> t(transfer.total()>0 ? "compare" : "wait");
            case RENDER -> t("render",transfer.scanned(),transfer.regions());
            case COMPARE -> t("compare");
            case RECEIVE -> t("receive");
            case SAVING -> t("saving");
            case DONE -> transfer.errors()>0 ? t("partial",transfer.errors()) : t(transfer.total()==0?"empty":"done");
            case CANCELLED -> t("cancelled");
            case FAILED -> t("err"+transfer.code());
        };
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float delta) {
        g.fill(0,0,width,height,0x98070e14);
        g.fill(left-11,y-2,left+w+11,y+219,0xfb101c24);
        g.fill(left-11,y-2,left+w+11,y,0xff49caa6);
        line(g,title,6,TEXT,w);
        String hint = t("drag").getString();
        if (font.width(hint)+font.width(title)+10 < w) right(g,hint,6,DIM);
        Scope shown = transfer.active() ? transfer.scope() : view;
        String dim = shown.dimension().replace("minecraft:","");
        line(g,t("dim",dim),18,DIM,w-64);
        right(g,"256 × 256",18,ACCENT);
        int third=(w-6)/3;
        int activeX=left+mode*(third+3);
        g.fill(activeX,y+49,mode==2?left+w:activeX+third,y+50,0xff49caa6);
        int part=(w-12)/4;
        if (mode==Scope.RECT) {
            for(int i=0;i<4;i++) g.text(font,axis(i),left+(part+4)*i,y+53,DIM,false);
        } else {
            line(g,t(mode==Scope.ALL?"alldesc":"dimdesc"),61,TEXT,w);
        }
        Scope s=selected();
        line(g,s==null?t("invalid"):mode==Scope.RECT?t("tiles",s.tileCount()):t("generated"),108,s==null?ALERT:DIM,w);
        g.fill(left,y+123,left+w,y+124,0xff364650);
        boolean warn=transfer.state()==TransferClient.State.FAILED || !transfer.permitted() || transfer.errors()>0;
        line(g,status(),130,warn?ALERT:TEXT,w-40);
        int percent=(int)Math.floor(transfer.progress()*100);
        right(g,percent+"%",130,ACCENT);
        g.fill(left,y+143,left+w,y+151,0xff304550);
        int bar=(int)(Math.min(1.0,transfer.progress())*w);
        if (bar>0) g.fill(left,y+143,left+bar,y+151,warn?ALERT:0xff39be98);
        if (transfer.active() && bar==0) {
            int pos=(int)((System.nanoTime()/10_000_000)%(w-25));
            g.fill(left+pos,y+143,left+pos+25,y+151,ACCENT);
        }
        line(g,t("stats",transfer.applied(),transfer.skipped(),transfer.total()),157,DIM,w);
        if (transfer.bytes()>0) {
            String size=String.format(Locale.ROOT,"%.1f KiB",transfer.bytes()/1024.0);
            if (transfer.active()) size+=String.format(Locale.ROOT,"   %.1f KiB/s",transfer.rate());
            right(g,size,171,TEXT);
        }
        line(g,t("cap",transfer.global(),transfer.personal()),171,DIM,transfer.bytes()>0?w-128:w);
        super.extractRenderState(g,mx,my,delta);
    }
}
