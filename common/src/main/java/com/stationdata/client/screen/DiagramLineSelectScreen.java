package com.stationdata.client.screen;

import com.stationdata.data.LineRecord;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Simple selector screen listing all lines and their basic metadata for {@link DiagramEditorScreen}.
 */
public final class DiagramLineSelectScreen extends Screen {

    private final Screen parent;
    private final List<LineRecord> lines;
    private final String currentLineId;
    private final Consumer<String> onSelect;

    private int page = 0;
    private int perPage = 8;
    private int panelLeft, panelW, listTop;

    public DiagramLineSelectScreen(Screen parent,
                                   List<LineRecord> lines,
                                   String currentLineId,
                                   Consumer<String> onSelect) {
        super(Component.translatable("gui.stationdata.diagram.select_line.title"));
        this.parent = parent;
        this.lines = lines == null ? List.of() : new ArrayList<>(lines);
        this.currentLineId = currentLineId == null ? "" : currentLineId;
        this.onSelect = onSelect;
    }

    @Override
    protected void init() {
        clearWidgets();
        this.panelW = Math.min(420, this.width - 24);
        this.panelLeft = (this.width - panelW) / 2;
        this.listTop = 34;
        final int bottomY = this.height - 30;
        this.perPage = Math.max(1, (bottomY - listTop - 6) / 26);

        final int totalPages = Math.max(1, (lines.size() + perPage - 1) / perPage);
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        final int start = page * perPage;
        final int end = Math.min(lines.size(), start + perPage);
        int y = listTop;
        for (int i = start; i < end; i++) {
            final LineRecord line = lines.get(i);
            final boolean isCurrent = line.lineId.equals(currentLineId);
            final int btnW = 54;
            final Button useBtn = addRenderableWidget(Button.builder(
                    Component.translatable(isCurrent
                            ? "gui.stationdata.diagram.in_use"
                            : "gui.stationdata.diagram.select"),
                    b -> {
                        if (onSelect != null) onSelect.accept(line.lineId);
                        onClose();
                    }).bounds(panelLeft + panelW - btnW - 4, y + 3, btnW, 18).build());
            useBtn.active = !isCurrent;
            y += 26;
        }

        if (totalPages > 1) {
            final int py = bottomY;
            addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                page = Math.max(0, page - 1);
                init();
            }).bounds(panelLeft, py, 24, 20).build()).active = page > 0;
            addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                page = Math.min(totalPages - 1, page + 1);
                init();
            }).bounds(panelLeft + 28, py, 24, 20).build()).active = page < totalPages - 1;
        }

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.back"), b -> onClose())
                .bounds(this.width / 2 - 42, bottomY, 84, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.drawCenteredString(this.font, this.title, this.width / 2, 12, 0xFFFFFF);

        if (lines.isEmpty()) {
            g.drawCenteredString(this.font, Component.translatable("gui.stationdata.diagram.no_line"),
                    this.width / 2, this.height / 2, 0xAAAAAA);
        } else {
            final int start = page * perPage;
            final int end = Math.min(lines.size(), start + perPage);
            int y = listTop;
            for (int i = start; i < end; i++) {
                final LineRecord line = lines.get(i);
                final boolean isCurrent = line.lineId.equals(currentLineId);
                g.fill(panelLeft, y, panelLeft + panelW, y + 24, isCurrent ? 0x4433AAFF : 0x33181C24);
                g.renderOutline(panelLeft, y, panelW, 24, isCurrent ? 0xFF44AAFF : 0xFF3A4458);

                final int color = 0xFF000000 | parseHexColor(line.ringColor, 0x4488CC);
                g.fill(panelLeft + 4, y + 4, panelLeft + 10, y + 20, color);

                final String title = line.displayLabel();
                final String info = line.transportMode
                        + "  ·  " + Component.translatable("gui.stationdata.diagram.line_meta",
                        line.stops.size(), line.services.size()).getString();
                final int maxTextW = panelW - 80;
                g.drawString(this.font, clipByWidth(title, maxTextW), panelLeft + 16, y + 3, 0xFFFFFF, false);
                g.drawString(this.font, clipByWidth(info, maxTextW), panelLeft + 16, y + 13, 0xAABBCC, false);
                y += 26;
            }
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private String clipByWidth(String text, int maxPx) {
        if (text == null || text.isEmpty() || maxPx <= 8) return "";
        if (this.font.width(text) <= maxPx) return text;
        final int ellW = this.font.width("…");
        return this.font.plainSubstrByWidth(text, Math.max(4, maxPx - ellW)) + "…";
    }

    private static int parseHexColor(String raw, int fallback) {
        if (raw != null) {
            String s = raw.trim();
            if (s.startsWith("#")) s = s.substring(1);
            else if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
            if (s.length() == 6) {
                try {
                    return Integer.parseInt(s, 16) & 0xFFFFFF;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return fallback & 0xFFFFFF;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
