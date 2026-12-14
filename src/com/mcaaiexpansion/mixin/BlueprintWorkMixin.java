package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.client.PlannerWork;
import com.mcaaiexpansion.net.WorkPayloads;
import net.conczin.mca.client.gui.BlueprintScreen;
import net.conczin.mca.client.gui.ExtendedScreen;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * A Work page in MCA's town planner: the village's builds and paid work areas, who is on them, and buttons to show
 * the outline, dismiss a worker or cancel. The same builds and areas are outlined on the planner's map; clicking one
 * there opens it on the Work page.
 */
@Mixin(value = BlueprintScreen.class, remap = false)
public abstract class BlueprintWorkMixin extends ExtendedScreen implements PlannerWork.Host {
    @Shadow
    private Village village;
    @Shadow
    private String page;

    @Shadow
    private void setPage(String page) {
    }

    @Unique
    private static final String MCAAI_PAGE = "mcaai_work";
    @Unique
    private static final int MCAAI_ROW = 14;
    @Unique
    private static final int MCAAI_ROWS = 14;
    @Unique
    private static final int BUILD_COLOUR = 0xFFFFB040;
    @Unique
    private static final int WORK_COLOUR = 0xFF70E070;

    @Unique
    private static int mcaai$scroll;
    @Unique
    private static String mcaai$selected = "";
    @Unique
    private String mcaai$armed = "";
    @Unique
    private long mcaai$armedUntil;
    @Unique
    private Button mcaai$tab;
    @Unique
    private boolean mcaai$redraw;

    /** One line of the page: an entry's title, its state, or one of its workers. */
    @Unique
    private record McaaiRow(WorkPayloads.Entry entry, int kind, WorkPayloads.Worker worker) {
    }

    protected BlueprintWorkMixin(Component title) {
        super(title);
    }

    // ---- the tab and the page ----

    @Inject(method = "setPage", at = @At("TAIL"), remap = false, require = 0)
    private void mcaai$addTab(String p, CallbackInfo ci) {
        if (!p.equals(this.page) || p.equals("rename") || p.equals("empty") || p.equals("waiting") || p.equals("close")) {
            return;
        }
        if (this.mcaai$tab != null && this.children().contains(this.mcaai$tab)) {
            return; // "refresh" sets the map page from inside setPage: the tab is already there
        }
        // under MCA's own page buttons (5 or 6 of them depending on the version)
        int bx = this.width / 2 - 180;
        int by = this.height / 2 - 56;
        for (var r : this.children()) {
            if (r instanceof net.minecraft.client.gui.components.AbstractWidget w && w.getX() == bx && w.getWidth() == 80) {
                by = Math.max(by, w.getY() + 22);
            }
        }
        this.mcaai$tab = Button.builder(Component.literal("Work"), b -> this.setPage(MCAAI_PAGE)).bounds(bx, by, 80, 20).build();
        this.mcaai$tab.active = !MCAAI_PAGE.equals(this.page);
        this.addRenderableWidget(this.mcaai$tab);
        if (!this.mcaai$redraw && this.village != null && (MCAAI_PAGE.equals(this.page) || "map".equals(this.page) || "advanced".equals(this.page))) {
            PlannerWork.request(this.village.getId(), false);
        }
        if (MCAAI_PAGE.equals(this.page)) {
            mcaai$buttons();
        }
    }

    @Inject(method = "setVillage", at = @At("TAIL"), remap = false, require = 0)
    private void mcaai$villageArrived(Village v, CallbackInfo ci) {
        if (v != null) {
            PlannerWork.request(v.getId(), true);
        }
    }

    @Override
    public void mcaai$workUpdated() {
        if (MCAAI_PAGE.equals(this.page)) {
            this.mcaai$redraw = true; // rebuild the buttons for the new list, without asking for it again
            try {
                this.setPage(MCAAI_PAGE);
            } finally {
                this.mcaai$redraw = false;
            }
        }
    }

    @Unique
    private List<McaaiRow> mcaai$rows() {
        List<McaaiRow> rows = new ArrayList<>();
        for (WorkPayloads.Entry e : PlannerWork.current(this.village)) {
            rows.add(new McaaiRow(e, 0, null));
            rows.add(new McaaiRow(e, 1, null));
            for (WorkPayloads.Worker w : e.workers()) {
                rows.add(new McaaiRow(e, 2, w));
            }
        }
        return rows;
    }

    @Unique
    private int mcaai$left() {
        return this.width / 2 - 90;
    }

    @Unique
    private int mcaai$right() {
        return this.width / 2 + 182;
    }

    @Unique
    private int mcaai$top() {
        return this.height / 2 - 78;
    }

    @Unique
    private static String mcaai$key(WorkPayloads.Entry e) {
        return e.kind() + ":" + e.id();
    }

    @Unique
    private void mcaai$buttons() {
        List<McaaiRow> rows = mcaai$rows();
        mcaai$scroll = Math.max(0, Math.min(mcaai$scroll, Math.max(0, rows.size() - MCAAI_ROWS)));
        int right = mcaai$right();
        int y = mcaai$top();
        boolean armedLive = System.currentTimeMillis() < this.mcaai$armedUntil;
        for (int i = mcaai$scroll; i < Math.min(rows.size(), mcaai$scroll + MCAAI_ROWS); i++, y += MCAAI_ROW) {
            McaaiRow r = rows.get(i);
            WorkPayloads.Entry e = r.entry();
            if (r.kind() == 0) {
                String cancelKey = "cancel:" + mcaai$key(e);
                boolean armed = armedLive && cancelKey.equals(this.mcaai$armed);
                this.addRenderableWidget(Button.builder(Component.literal(armed ? "Sure?" : "Cancel").withStyle(armed ? ChatFormatting.RED : ChatFormatting.RESET),
                        b -> mcaai$confirm(cancelKey, e, "cancel", null)).bounds(right - 44, y - 1, 44, 12).build());
                this.addRenderableWidget(Button.builder(Component.literal("Show"), b -> PlannerWork.act(this.village.getId(), e, "show", null))
                        .bounds(right - 82, y - 1, 36, 12).build());
            } else if (r.kind() == 2 && "build".equals(e.kind())) {
                String key = "dismiss:" + mcaai$key(e) + ":" + r.worker().id();
                boolean armed = armedLive && key.equals(this.mcaai$armed);
                this.addRenderableWidget(Button.builder(Component.literal(armed ? "Sure?" : "Dismiss").withStyle(armed ? ChatFormatting.RED : ChatFormatting.RESET),
                        b -> mcaai$confirm(key, e, "dismiss", r.worker().id())).bounds(right - 50, y - 1, 50, 12).build());
            }
        }
        if (rows.size() > MCAAI_ROWS) {
            int x = right + 4;
            Button up = Button.builder(Component.literal("▲"), b -> {
                mcaai$scroll = Math.max(0, mcaai$scroll - (MCAAI_ROWS - 2));
                this.setPage(MCAAI_PAGE);
            }).bounds(x, mcaai$top() - 1, 14, 14).build();
            Button down = Button.builder(Component.literal("▼"), b -> {
                mcaai$scroll = mcaai$scroll + (MCAAI_ROWS - 2);
                this.setPage(MCAAI_PAGE);
            }).bounds(x, mcaai$top() + (MCAAI_ROWS - 1) * MCAAI_ROW - 3, 14, 14).build();
            up.active = mcaai$scroll > 0;
            down.active = mcaai$scroll + MCAAI_ROWS < rows.size();
            this.addRenderableWidget(up);
            this.addRenderableWidget(down);
        }
    }

    /** Cancel and dismiss want a second press within 4 seconds. */
    @Unique
    private void mcaai$confirm(String key, WorkPayloads.Entry e, String action, String worker) {
        if (key.equals(this.mcaai$armed) && System.currentTimeMillis() < this.mcaai$armedUntil) {
            this.mcaai$armed = "";
            PlannerWork.act(this.village.getId(), e, action, worker);
        } else {
            this.mcaai$armed = key;
            this.mcaai$armedUntil = System.currentTimeMillis() + 4000;
            this.setPage(MCAAI_PAGE);
        }
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("TAIL"), remap = false, require = 0)
    private void mcaai$render(GuiGraphics g, int mouseX, int mouseY, float partial, CallbackInfo ci) {
        if (this.village == null) {
            return;
        }
        if (MCAAI_PAGE.equals(this.page)) {
            if (!this.mcaai$armed.isEmpty() && System.currentTimeMillis() >= this.mcaai$armedUntil) {
                this.mcaai$armed = "";
                this.setPage(MCAAI_PAGE); // the "Sure?" timed out
                return;
            }
            mcaai$drawPage(g);
        } else if ("map".equals(this.page) || "advanced".equals(this.page)) {
            mcaai$drawMap(g, mouseX, mouseY);
        }
        if (System.currentTimeMillis() < PlannerWork.noteUntil && !PlannerWork.note.isEmpty()) {
            g.drawCenteredString(this.font, PlannerWork.note, this.width / 2 + 46, this.height / 2 + 120, 0xFFFFE080);
        }
    }

    @Unique
    private void mcaai$drawPage(GuiGraphics g) {
        int left = mcaai$left();
        int right = mcaai$right();
        g.drawString(this.font, Component.literal("Work in " + this.village.getName()).withStyle(ChatFormatting.BOLD), left, mcaai$top() - 20, 0xFFFFFFFF);
        List<McaaiRow> rows = mcaai$rows();
        if (rows.isEmpty()) {
            g.drawString(this.font, "No builds or paid work in this village right now.", left, mcaai$top(), 0xFFAAAAAA);
            g.drawString(this.font, "Ask a builder to build something, or hire a villager for work.", left, mcaai$top() + 12, 0xFF888888);
            return;
        }
        int y = mcaai$top();
        for (int i = mcaai$scroll; i < Math.min(rows.size(), mcaai$scroll + MCAAI_ROWS); i++, y += MCAAI_ROW) {
            McaaiRow r = rows.get(i);
            WorkPayloads.Entry e = r.entry();
            boolean build = "build".equals(e.kind());
            if (r.kind() == 0) {
                if (mcaai$key(e).equals(mcaai$selected)) {
                    g.fill(left - 3, y - 3, right + 2, y + MCAAI_ROW * 2 - 3, 0x40FFFFFF);
                }
                g.fill(left, y + 1, left + 6, y + 7, build ? BUILD_COLOUR : WORK_COLOUR);
                String title = e.title() + (e.pct() >= 0 && build ? "  " + e.pct() + "%" : "");
                g.drawString(this.font, this.font.plainSubstrByWidth(title, right - left - 96), left + 10, y, 0xFFFFFFFF);
            } else if (r.kind() == 1) {
                String line = e.state() + (e.owner().isEmpty() ? "" : " · for " + e.owner());
                g.drawString(this.font, this.font.plainSubstrByWidth(line, right - left - 10), left + 10, y, 0xFFAAAAAA);
            } else {
                String line = r.worker().name() + (r.worker().doing().isEmpty() ? "" : ": " + r.worker().doing());
                int room = right - left - 20 - (build ? 54 : 0);
                g.drawString(this.font, this.font.plainSubstrByWidth(line, room), left + 20, y, 0xFFDDDDDD);
            }
        }
    }

    // ---- the map ----

    @Unique
    private int[] mcaai$rect(PlannerWork.MapView v, WorkPayloads.Entry e) {
        int x0 = (int) Math.floor(v.x(e.minX())), z0 = (int) Math.floor(v.y(e.minZ()));
        int x1 = (int) Math.ceil(v.x(e.maxX() + 1)), z1 = (int) Math.ceil(v.y(e.maxZ() + 1));
        x1 = Math.max(x1, x0 + 2);
        z1 = Math.max(z1, z0 + 2);
        if (x1 <= v.left() + 1 || x0 >= v.right() - 1 || z1 <= v.top() + 1 || z0 >= v.bottom() - 1) {
            return null;
        }
        return new int[]{Math.max(x0, v.left()), Math.max(z0, v.top()), Math.min(x1, v.right()), Math.min(z1, v.bottom())};
    }

    @Unique
    private void mcaai$drawMap(GuiGraphics g, int mouseX, int mouseY) {
        List<WorkPayloads.Entry> entries = PlannerWork.current(this.village);
        if (entries.isEmpty()) {
            return;
        }
        PlannerWork.MapView v = PlannerWork.map((BlueprintScreen) (Object) this, this.village);
        if (v == null) {
            return;
        }
        WorkPayloads.Entry hovered = null;
        g.pose().pushPose();
        g.pose().translate(0, 0, 200); // over MCA's map, under tooltips
        for (WorkPayloads.Entry e : entries) {
            int[] r = mcaai$rect(v, e);
            if (r == null) {
                continue;
            }
            int c = "build".equals(e.kind()) ? BUILD_COLOUR : WORK_COLOUR;
            g.fill(r[0], r[1], r[2], r[1] + 1, c);
            g.fill(r[0], r[3] - 1, r[2], r[3], c);
            g.fill(r[0], r[1], r[0] + 1, r[3], c);
            g.fill(r[2] - 1, r[1], r[2], r[3], c);
            g.fill(r[0] + 1, r[1] + 1, r[2] - 1, r[3] - 1, (c & 0x00FFFFFF) | 0x30000000);
            if (mouseX >= r[0] && mouseX < r[2] && mouseY >= r[1] && mouseY < r[3]) {
                hovered = e;
            }
        }
        g.pose().popPose();
        if (hovered != null) {
            List<Component> tip = new ArrayList<>();
            boolean build = "build".equals(hovered.kind());
            tip.add(Component.literal(hovered.title() + (build && hovered.pct() >= 0 ? "  " + hovered.pct() + "%" : ""))
                    .withStyle(build ? ChatFormatting.GOLD : ChatFormatting.GREEN));
            tip.add(Component.literal(hovered.state()).withStyle(ChatFormatting.GRAY));
            if (!hovered.owner().isEmpty()) {
                tip.add(Component.literal("For " + hovered.owner()).withStyle(ChatFormatting.GRAY));
            }
            for (WorkPayloads.Worker w : hovered.workers()) {
                tip.add(Component.literal(" " + w.name()));
            }
            tip.add(Component.literal("Click to open it on the Work page").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
            // just above the pointer: MCA shows its own building tooltip from the pointer down
            int w = 0;
            for (Component c : tip) {
                w = Math.max(w, this.font.width(c));
            }
            int h = tip.size() * 10 + 2;
            int x = mouseX, y = mouseY - h - 10; // the game draws a tooltip 12 right of and 12 above the point it is given
            if (y < 16) { // no room above: to the left of the pointer
                x = Math.max(-8, mouseX - w - 32);
                y = mouseY;
            }
            g.renderComponentTooltip(this.font, tip, x, y);
        }
    }

    @Inject(method = {"mouseClicked", "m_6375_"}, at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$mapClick(double mouseX, double mouseY, int button, CallbackInfoReturnable<Boolean> cir) {
        if (button != 0 || this.village == null || !("map".equals(this.page) || "advanced".equals(this.page))) {
            return;
        }
        PlannerWork.MapView v = PlannerWork.map((BlueprintScreen) (Object) this, this.village);
        if (v == null) {
            return;
        }
        for (var c : this.children()) {
            if (c.isMouseOver(mouseX, mouseY)) {
                return; // a map button, not the map
            }
        }
        for (WorkPayloads.Entry e : PlannerWork.current(this.village)) {
            int[] r = mcaai$rect(v, e);
            if (r != null && mouseX >= r[0] && mouseX < r[2] && mouseY >= r[1] && mouseY < r[3]) {
                mcaai$selected = mcaai$key(e);
                int row = 0;
                for (McaaiRow x : mcaai$rows()) {
                    if (x.kind() == 0 && mcaai$key(x.entry()).equals(mcaai$selected)) {
                        break;
                    }
                    row++;
                }
                mcaai$scroll = row;
                this.setPage(MCAAI_PAGE);
                cir.setReturnValue(true);
                return;
            }
        }
    }
}
