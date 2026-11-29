package xyz.ersi.immersivepanoramas.client.config;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;
import xyz.ersi.immersivepanoramas.client.ModLogger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

public class ConfigScreen extends Screen {
    private static final Component TITLE = Component.translatable("immersivepanoramas.config.title");
    private static final Component HINT_BLOCK_LIST = Component.translatable("immersivepanoramas.config.hint.block_list");
    private static final Component HINT_ALLOW_LIST = Component.translatable("immersivepanoramas.config.hint.allow_list");
    private static final Component LOADING_LIST_TEXT = Component.translatable("immersivepanoramas.config.list.loading");
    private static final Component EMPTY_LIST_TEXT = Component.translatable("immersivepanoramas.config.list.empty");
    private static final Component STATUS_BLOCKED = Component.translatable("immersivepanoramas.config.status.blocked").withStyle(ChatFormatting.RED);
    private static final Component STATUS_ALLOWED = Component.translatable("immersivepanoramas.config.status.allowed").withStyle(ChatFormatting.GREEN);

    private static final int CONTENT_WIDTH = 310;
    private static final int TOTAL_HEIGHT = 280;
    private static final int MAX_LIST_HEIGHT = 112;
    private static final int LIST_ROW_HEIGHT = 28;

    private final Screen parent;
    private final ModConfig config;
    private FilterSelectionList list;
    private CycleButton<ModConfig.FilterMode> modeButton;
    private List<FilterTarget> cachedTargets;
    private boolean loadingTargets;
    private boolean closed;

    private int startY;
    private int titleY;
    private int hintY;

    public ConfigScreen(Screen parent) {
        super(TITLE);
        this.parent = parent;
        this.config = ModConfig.getInstance();
    }

    @Override
    protected void init() {
        this.closed = false;

        int halfWidth = 150;
        int gap = 10;
        int leftX = (this.width - CONTENT_WIDTH) / 2;
        int rightX = leftX + halfWidth + gap;

        this.startY = Math.max(12, (this.height - TOTAL_HEIGHT) / 2);
        this.titleY = this.startY;
        int modY = this.titleY + 18;
        int resolutionY = modY + 24;
        int captureTogglesY = resolutionY + 24;
        int modeY = captureTogglesY + 24;
        this.hintY = modeY + 24;
        int listY = this.hintY + 14;
        int listHeight = Mth.clamp(this.height - listY - 44, LIST_ROW_HEIGHT, MAX_LIST_HEIGHT);
        int doneY = listY + listHeight + 12;

        boolean disabledByConflict = ModConfig.isDisabledByConflict();
        CycleButton<Boolean> modBtn = CycleButton.booleanBuilder(
                Component.translatable("options.on").withStyle(ChatFormatting.GREEN),
                Component.translatable("options.off").withStyle(ChatFormatting.RED)
            )
            .withInitialValue(!disabledByConflict && this.config.enabled)
            .create(leftX, modY, halfWidth, 20, Component.translatable("immersivepanoramas.config.option.mod"), (btn, val) -> {
                this.config.enabled = val;
                this.config.save();
            });
        if (disabledByConflict) {
            modBtn.active = false;
            modBtn.setTooltip(Tooltip.create(Component.translatable(
                "immersivepanoramas.config.option.mod.tooltip.conflict",
                ModConfig.getConflictingModName()
            )));
        } else {
            modBtn.setTooltip(Tooltip.create(Component.translatable("immersivepanoramas.config.option.mod.tooltip")));
        }
        this.addRenderableWidget(modBtn);

        CycleButton<Boolean> alignBtn = CycleButton.booleanBuilder(
                Component.translatable("options.on").withStyle(ChatFormatting.GREEN),
                Component.translatable("options.off").withStyle(ChatFormatting.RED)
            )
            .withInitialValue(this.config.alignPlayerRotation)
            .create(rightX, modY, halfWidth, 20, Component.translatable("immersivepanoramas.config.option.align_view"), (btn, val) -> {
                this.config.alignPlayerRotation = val;
                this.config.save();
            });
        alignBtn.setTooltip(Tooltip.create(Component.translatable("immersivepanoramas.config.option.align_view.tooltip")));
        this.addRenderableWidget(alignBtn);

        CycleButton<ModConfig.CaptureResolution> resolutionBtn = CycleButton.<ModConfig.CaptureResolution>builder(
                resolution -> resolution == ModConfig.CaptureResolution.AUTO
                    ? Component.translatable("immersivepanoramas.config.option.resolution.auto")
                    : Component.translatable("immersivepanoramas.config.option.resolution.px", resolution.getFaceSize())
            )
            .withInitialValue(this.config.captureResolution)
            .withValues(ModConfig.CaptureResolution.values())
            .withTooltip(resolution -> Tooltip.create(Component.translatable(switch (resolution) {
                case AUTO -> "immersivepanoramas.config.option.resolution.tooltip.auto";
                case STANDARD -> "immersivepanoramas.config.option.resolution.tooltip.standard";
                case HIGH -> "immersivepanoramas.config.option.resolution.tooltip.high";
                case ULTRA -> "immersivepanoramas.config.option.resolution.tooltip.ultra";
            })))
            .create(leftX, resolutionY, CONTENT_WIDTH, 20, Component.translatable("immersivepanoramas.config.option.resolution"), (btn, val) -> {
                this.config.captureResolution = val;
                this.config.save();
            });
        this.addRenderableWidget(resolutionBtn);

        CycleButton<Boolean> spBtn = CycleButton.booleanBuilder(
                Component.translatable("options.on").withStyle(ChatFormatting.GREEN),
                Component.translatable("options.off").withStyle(ChatFormatting.RED)
            )
            .withInitialValue(this.config.enableSingleplayer)
            .create(leftX, captureTogglesY, halfWidth, 20, Component.translatable("immersivepanoramas.config.option.singleplayer"), (btn, val) -> {
                this.config.enableSingleplayer = val;
                this.config.save();
            });
        spBtn.setTooltip(Tooltip.create(Component.translatable("immersivepanoramas.config.option.singleplayer.tooltip")));
        this.addRenderableWidget(spBtn);

        CycleButton<Boolean> mpBtn = CycleButton.booleanBuilder(
                Component.translatable("options.on").withStyle(ChatFormatting.GREEN),
                Component.translatable("options.off").withStyle(ChatFormatting.RED)
            )
            .withInitialValue(this.config.enableMultiplayer)
            .create(rightX, captureTogglesY, halfWidth, 20, Component.translatable("immersivepanoramas.config.option.multiplayer"), (btn, val) -> {
                this.config.enableMultiplayer = val;
                this.config.save();
            });
        mpBtn.setTooltip(Tooltip.create(Component.translatable("immersivepanoramas.config.option.multiplayer.tooltip")));
        this.addRenderableWidget(mpBtn);

        this.modeButton = CycleButton.<ModConfig.FilterMode>builder(
                mode -> switch (mode) {
                    case ALLOW_LIST -> Component.translatable(mode.getTranslationKey()).withStyle(ChatFormatting.GREEN);
                    case BLOCK_LIST -> Component.translatable(mode.getTranslationKey()).withStyle(ChatFormatting.RED);
                }
            )
            .withInitialValue(this.config.filterMode)
            .withValues(ModConfig.FilterMode.values())
            .withTooltip(mode -> Tooltip.create(Component.translatable(switch (mode) {
                case BLOCK_LIST -> "immersivepanoramas.config.mode.block_list.tooltip";
                case ALLOW_LIST -> "immersivepanoramas.config.mode.allow_list.tooltip";
            })))
            .create(leftX, modeY, CONTENT_WIDTH, 20, Component.translatable("immersivepanoramas.config.option.mode"), (btn, val) -> {
                this.config.filterMode = val;
                this.config.save();
            });
        this.addRenderableWidget(this.modeButton);

        this.list = new FilterSelectionList(this.minecraft, CONTENT_WIDTH, listHeight, listY, LIST_ROW_HEIGHT);
        this.list.setX(leftX);
        this.addRenderableWidget(this.list);

        Button doneBtn = Button.builder(CommonComponents.GUI_DONE, btn -> this.onClose())
            .bounds((this.width - 150) / 2, doneY, 150, 20)
            .tooltip(Tooltip.create(Component.translatable("immersivepanoramas.config.done.tooltip")))
            .build();
        this.addRenderableWidget(doneBtn);

        if (this.cachedTargets != null) {
            this.populateEntries();
        } else if (!this.loadingTargets && this.minecraft != null) {
            this.startTargetLoad();
        }
    }

    private void startTargetLoad() {
        Minecraft mc = this.minecraft;
        if (mc == null) {
            return;
        }
        this.loadingTargets = true;
        ServerData currentServer = mc.getCurrentServer();
        String currentServerIp = currentServer != null ? currentServer.ip : null;
        String currentServerName = currentServer != null ? currentServer.name : null;

        loadTargetsAsync(mc, currentServerIp, currentServerName).whenComplete((targets, error) -> mc.execute(() -> {
            this.loadingTargets = false;
            if (this.closed || mc.screen != this) {
                return;
            }
            if (error != null) {
                ModLogger.error("Failed to load worlds and servers", error);
                this.cachedTargets = List.of();
            } else {
                this.cachedTargets = targets;
            }
            this.populateEntries();
        }));
    }

    private void populateEntries() {
        if (this.list == null || this.cachedTargets == null) {
            return;
        }
        this.list.clear();
        for (FilterTarget target : this.cachedTargets) {
            this.list.add(new FilterEntry(target.type(), target.title(), target.identifier()));
        }
    }

    private static CompletableFuture<List<FilterTarget>> loadTargetsAsync(Minecraft minecraft,
                                                                          String currentServerIp,
                                                                          String currentServerName) {
        CompletableFuture<List<FilterTarget>> worldsFuture = CompletableFuture
            .supplyAsync(() -> {
                try {
                    return minecraft.getLevelSource().findLevelCandidates();
                } catch (Exception e) {
                    ModLogger.error("Failed to load singleplayer worlds", e);
                    return null;
                }
            }, Util.ioPool())
            .thenCompose(candidates -> {
                if (candidates == null) {
                    return CompletableFuture.completedFuture(List.<FilterTarget>of());
                }
                return minecraft.getLevelSource().loadLevelSummaries(candidates).handle((summaries, err) -> {
                    List<FilterTarget> worlds = new ArrayList<>();
                    if (summaries != null && !summaries.isEmpty()) {
                        for (LevelSummary summary : summaries) {
                            worlds.add(new FilterTarget(TargetType.SINGLEPLAYER, summary.getLevelName(), summary.getLevelId()));
                        }
                    } else {
                        for (LevelStorageSource.LevelDirectory dir : candidates.levels()) {
                            String folderName = dir.directoryName();
                            worlds.add(new FilterTarget(TargetType.SINGLEPLAYER, folderName, folderName));
                        }
                    }
                    return worlds;
                });
            });

        CompletableFuture<List<FilterTarget>> serversFuture = CompletableFuture.supplyAsync(() -> {
            List<FilterTarget> servers = new ArrayList<>();
            Set<String> seenIps = new HashSet<>();
            try {
                ServerList serverList = new ServerList(minecraft);
                serverList.load();
                for (int i = 0; i < serverList.size(); i++) {
                    ServerData server = serverList.get(i);
                    String trimmedIp = server.ip == null ? "" : server.ip.trim();
                    if (trimmedIp.isEmpty()) {
                        continue;
                    }
                    seenIps.add(trimmedIp.toLowerCase(Locale.ROOT));
                    servers.add(new FilterTarget(TargetType.MULTIPLAYER, server.name, trimmedIp));
                }
            } catch (Exception e) {
                ModLogger.error("Failed to load multiplayer servers", e);
            }

            if (currentServerIp != null) {
                String trimmedIp = currentServerIp.trim();
                if (!trimmedIp.isEmpty() && seenIps.add(trimmedIp.toLowerCase(Locale.ROOT))) {
                    String title = (currentServerName != null && !currentServerName.isBlank()) ? currentServerName : trimmedIp;
                    servers.add(new FilterTarget(TargetType.MULTIPLAYER, title, trimmedIp));
                }
            }
            return servers;
        }, Util.ioPool());

        return worldsFuture.thenCombine(serversFuture, (worlds, servers) -> {
            List<FilterTarget> combined = new ArrayList<>(worlds.size() + servers.size());
            combined.addAll(worlds);
            combined.addAll(servers);
            return List.copyOf(combined);
        });
    }

    private record FilterTarget(TargetType type, String title, String identifier) {}

    @Override
    public void removed() {
        this.closed = true;
        super.removed();
    }

    @Override
    public void onClose() {
        this.config.save();
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float a) {
        super.render(graphics, mouseX, mouseY, a);

        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.titleY, 0xFFFFFFFF);

        int leftX = (this.width - CONTENT_WIDTH) / 2;

        Component hint = this.config.filterMode == ModConfig.FilterMode.BLOCK_LIST
            ? HINT_BLOCK_LIST
            : HINT_ALLOW_LIST;
        graphics.drawCenteredString(this.font, hint, this.width / 2, this.hintY, 0xFFAAAAAA);

        if (this.list != null) {
            int listY = this.list.getY();
            int listHeight = this.list.getHeight();
            RenderSystem.enableBlend();
            graphics.fill(leftX - 1, listY - 1, leftX + CONTENT_WIDTH + 1, listY + listHeight + 1, 0x33FFFFFF);
            if (this.list.children().isEmpty()) {
                Component placeholder = this.loadingTargets ? LOADING_LIST_TEXT : EMPTY_LIST_TEXT;
                graphics.drawCenteredString(this.font, placeholder, this.width / 2, listY + listHeight / 2 - 4, 0xFFAAAAAA);
            }
        }
    }

    public enum TargetType {
        SINGLEPLAYER(Component.translatable("immersivepanoramas.config.tag.world"), "immersivepanoramas.config.detail.folder", 0xFF55FF55),
        MULTIPLAYER(Component.translatable("immersivepanoramas.config.tag.server"), "immersivepanoramas.config.detail.ip", 0xFF55FFFF);

        final Component tag;
        final String detailKey;
        final int color;

        TargetType(Component tag, String detailKey, int color) {
            this.tag = tag;
            this.detailKey = detailKey;
            this.color = color;
        }
    }

    public class FilterSelectionList extends ContainerObjectSelectionList<FilterEntry> {
        public FilterSelectionList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
            super(minecraft, width, height, y, itemHeight);
        }

        @Override
        public int getRowWidth() {
            return 290;
        }

        public void clear() {
            this.clearEntries();
        }

        public void add(FilterEntry entry) {
            this.addEntry(entry);
        }
    }

    public class FilterEntry extends ContainerObjectSelectionList.Entry<FilterEntry> {
        private final TargetType type;
        private final String title;
        private final String detail;
        private final Checkbox checkbox;
        private final List<Checkbox> children;

        public FilterEntry(TargetType type, String title, String identifier) {
            this.type = type;
            this.title = title;
            this.detail = Component.translatable(type.detailKey, identifier).getString();

            boolean isIncluded = type == TargetType.SINGLEPLAYER
                ? config.containsWorld(identifier)
                : config.containsServer(identifier);

            Font font = ConfigScreen.this.font;
            int boxSize = Checkbox.getBoxSize(font);

            this.checkbox = Checkbox.builder(CommonComponents.EMPTY, font)
                .selected(isIncluded)
                .onValueChange((cb, selected) -> {
                    if (type == TargetType.SINGLEPLAYER) {
                        config.setWorldFiltered(identifier, selected);
                    } else {
                        config.setServerFiltered(identifier, selected);
                    }
                    config.save();
                })
                .build();
            this.children = List.of(this.checkbox);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return this.children;
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return this.children;
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (this.checkbox.mouseClicked(mouseX, mouseY, button)) {
                return true;
            }
            if (this.isMouseOver(mouseX, mouseY)) {
                if (ConfigScreen.this.minecraft != null) {
                    this.checkbox.playDownSound(ConfigScreen.this.minecraft.getSoundManager());
                }
                this.checkbox.onPress();
                return true;
            }
            return false;
        }

        @Override
        public void render(GuiGraphics graphics, int index, int y, int x, int width, int height,
                           int mouseX, int mouseY, boolean isHovered, float tickProgress) {
            Font font = ConfigScreen.this.font;

            RenderSystem.enableBlend();
            graphics.fill(x, y, x + width, y + height, isHovered ? 0x22FFFFFF : 0x0EFFFFFF);

            int textLeft = x + 4;
            graphics.drawString(font, this.type.tag, textLeft, y + 4, this.type.color);
            int tagWidth = font.width(this.type.tag);

            int maxTextWidth = width - 88;
            String truncatedTitle = font.plainSubstrByWidth(this.title, Math.max(20, maxTextWidth - tagWidth - 4));
            graphics.drawString(font, truncatedTitle, textLeft + tagWidth + 4, y + 4, 0xFFFFFFFF);

            String truncatedDetail = font.plainSubstrByWidth(this.detail, Math.max(20, maxTextWidth));
            graphics.drawString(font, truncatedDetail, textLeft, y + 16, 0xFFAAAAAA);

            int boxSize = Checkbox.getBoxSize(font);
            int cbX = x + width - boxSize - 4;
            int cbY = y + (height - boxSize) / 2;
            this.checkbox.setWidth(boxSize);
            this.checkbox.setX(cbX);
            this.checkbox.setY(cbY);
            this.checkbox.render(graphics, mouseX, mouseY, tickProgress);

            if (this.checkbox.selected()) {
                boolean isBlock = config.filterMode == ModConfig.FilterMode.BLOCK_LIST;
                Component status = isBlock ? STATUS_BLOCKED : STATUS_ALLOWED;
                int statusColor = isBlock ? 0xFFFF5555 : 0xFF55FF55;
                int statusWidth = font.width(status);
                graphics.drawString(font, status, cbX - statusWidth - 4, y + (height - 9) / 2, statusColor);
            }
        }
    }
}
