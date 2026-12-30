package com.stationdata.client.screen;

import com.stationdata.data.DiagramRecord;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Selector screen for managing a line's diagrams (ダイヤ):
 * shows the currently active diagram, switch between diagrams, create a new one, or delete one.
 */
public final class DiagramSelectScreen extends Screen {

    private final Screen parent;
    private final String lineLabel;
    private final List<DiagramRecord> diagrams;
    private final String currentDiagramId;
    private final Consumer<String> onSelect;
    private final Runnable onCreateNew;
    private final Consumer<String> onDelete;

    private int page = 0;
    private int perPage = 8;
    private int panelLeft, panelW, listTop;

    public DiagramSelectScreen(Screen parent,
                               String lineLabel,
                               List<DiagramRecord> diagrams,
                               String currentDiagramId,
                               Consumer<String> onSelect,
                               Runnable onCreateNew,
                               Consumer<String> onDelete) {
        super(Component.translatable("gui.stationdata.diagram.select_dia.title"));
        this.parent = parent;
        this.lineLabel = lineLabel == null ? "" : lineLabel;
        this.diagrams = diagrams == null ? new ArrayList<>() : new ArrayList<>(diagrams);
        this.currentDiagramId = currentDiagramId == null ? "" : currentDiagramId;
        this.onSelect = onSelect;
        this.onCreateNew = onCreateNew;
        this.onDelete = onDelete;
    }

    @Override
    protected void init() {
        clearWidgets();
        this.panelW = Math.min(420, this.width - 24);
        this.panelLeft = (this.width - panelW) / 2;
        this.listTop = 36;
        final int bottomY = this.height - 30;
        this.perPage = Math.max(1, (bottomY - listTop - 6) / 26);

        final int totalPages = Math.max(1, (diagrams.size() + perPage - 1) / perPage);
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        final int start = page * perPage;
        final int end = Math.min(diagrams.size(), start + perPage);
        int y = listTop;
        for (int i = start; i < end; i++) {
            final DiagramRecord dia = diagrams.get(i);
            final boolean isCurrent = dia.diagramId.equals(currentDiagramId);

            final int delW = 36;
            final int useW = 54;
            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.del"), b -> {
                if (onDelete != null) onDelete.accept(dia.diagramId);
                diagrams.remove(dia);
                init();
            }).bounds(panelLeft + panelW - delW - 4, y + 3, delW, 18).build());

            final Button useBtn = addRenderableWidget(Button.builder(
                    Component.translatable(isCurrent
                            ? "gui.stationdata.diagram.in_use"
                            : "gui.stationdata.diagram.select"),
                    b -> {
                        if (onSelect != null) onSelect.accept(dia.diagramId);
                        onClose();
                    }).bounds(panelLeft + panelW - delW - useW - 8, y + 3, useW, 18).build());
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

        final int cx = this.width / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.new_dia"), b -> {
            if (onCreateNew != null) onCreateNew.run();
            onClose();
        }).bounds(cx - 88, bottomY, 84, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.back"), b -> onClose())
                .bounds(cx + 4, bottomY, 84, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        final String header = lineLabel.isEmpty() ? this.title.getString() : (this.title.getString() + " - " + lineLabel);
        g.drawCenteredString(this.font, clipByWidth(header, this.width - 20), this.width / 2, 12, 0xFFFFFF);

        if (diagrams.isEmpty()) {
            g.drawCenteredString(this.font, Component.translatable("gui.stationdata.diagram.no_dia"),
                    this.width / 2, this.height / 2, 0xAAAAAA);
        } else {
            final int start = page * perPage;
            final int end = Math.min(diagrams.size(), start + perPage);
            int y = listTop;
            for (int i = start; i < end; i++) {
                final DiagramRecord dia = diagrams.get(i);
                final boolean isCurrent = dia.diagramId.equals(currentDiagramId);
                g.fill(panelLeft, y, panelLeft + panelW, y + 24, isCurrent ? 0x4433CC66 : 0x33181C24);
                g.renderOutline(panelLeft, y, panelLeft + panelW, 24, isCurrent ? 0xFF44DD88 : 0xFF3A4458);

                final String badge = dia.active
                        ? ("[" + Component.translatable("gui.stationdata.diagram.in_use").getString() + "] ")
                        : "";
                final String title = badge + dia.displayLabel();
                final String meta = Component.translatable("gui.stationdata.diagram.dia_meta",
                        dia.trips.size(), dia.patterns.size()).getString();
                final int maxTextW = panelW - 112;
                g.drawString(this.font, clipByWidth(title, maxTextW), panelLeft + 8, y + 3,
                        dia.active ? 0x66FF99 : 0xFFFFFF, false);
                g.drawString(this.font, clipByWidth(meta, maxTextW), panelLeft + 8, y + 13, 0xAABBCC, false);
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

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
