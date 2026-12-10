package com.namedloot.config;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;

import java.util.List;
import java.util.function.Consumer;

/**
 * SINGLE merged list widget for the Profiles tab. Each entry represents one
 * profile and renders:
 * <ul>
 *   <li>Status icons: ★ (default profile), ▶ (currently active), 🔗 (bound to
 *       current world/server)</li>
 *   <li>The profile name — clicking the name area sets this profile as the
 *       default profile</li>
 *   <li>Inline action buttons: [Bind/Unbind] (only when in a world),
 *       [Rename], [Copy], [Delete] (delete omitted for built-in Default)</li>
 * </ul>
 *
 * <p>This widget replaces the previous three separate lists (profile
 * management, default-profile selector, current-world binding selector).</p>
 *
 * <p>Scrollbar drag and mouse-wheel scroll are handled by vanilla base classes.
 * Arrow-key navigation cycles through entries. Hover tooltips are captured and
 * drawn outside the scissor area by the screen via
 * {@link #renderPendingTooltip}.</p>
 */
public class ProfileManagementListWidget extends ObjectSelectionList<ProfileManagementListWidget.Entry> {

    public static class Option {
        public final String key;
        public String displayName;
        public boolean isActive;          // ▶ currently-active profile
        public boolean isDefault;         // ★ configured default profile
        public boolean isBuiltIn;         // cannot be deleted
        public boolean isBoundToCurrentWorld;  // 🔗 bound to current world/server

        public Option(String key, String displayName) {
            this.key = key;
            this.displayName = displayName;
        }
    }

    private final Consumer<String> onRenameRequested;
    private final Consumer<String> onCopyRequested;
    private final Consumer<String> onDeleteRequested;
    private final Consumer<String> onSetDefault;
    private final Consumer<String> onToggleBinding;
    private final RenameCallback onRenameConfirmed;
    private final boolean inWorld;

    /** The key of the profile currently being renamed inline (null = none). */
    private String renamingKey = null;

    /** Hovered entry's tooltip lines (set during render, drawn outside scissor). */
    private java.util.List<Component> pendingTooltip = null;
    private int pendingTooltipX = 0;
    private int pendingTooltipY = 0;

    /** Identifier for save/restore scroll across init(). */
    private String listId;

    /** Callback invoked when the user interacts with an entry — for arrow-key dispatch. */
    private Runnable onInteract;
    public void setOnInteract(Runnable r) { this.onInteract = r; }

    public interface RenameCallback {
        boolean confirm(String oldKey, String newDisplayName);
    }

    public ProfileManagementListWidget(Minecraft client,
                                       int width, int height, int top,
                                       int itemHeight,
                                       boolean inWorld,
                                       Consumer<String> onRenameRequested,
                                       Consumer<String> onCopyRequested,
                                       Consumer<String> onDeleteRequested,
                                       Consumer<String> onSetDefault,
                                       Consumer<String> onToggleBinding,
                                       RenameCallback onRenameConfirmed) {
        super(client, width, height, top, itemHeight);
        this.inWorld = inWorld;
        this.onRenameRequested = onRenameRequested;
        this.onCopyRequested = onCopyRequested;
        this.onDeleteRequested = onDeleteRequested;
        this.onSetDefault = onSetDefault;
        this.onToggleBinding = onToggleBinding;
        this.onRenameConfirmed = onRenameConfirmed;
    }

    public void setListId(String id) { this.listId = id; }
    public void setRenamingKey(String key) { this.renamingKey = key; }

    public Entry renamingEntry() {
        for (Entry e : this.children()) {
            if (e.renaming) return e;
        }
        return null;
    }
    public String getListId() { return listId; }

    public void setOptions(List<Option> options) {
        clearEntries();
        for (Option o : options) {
            Entry e = new Entry(o);
            if (o.key.equals(renamingKey)) {
                e.enterRenameMode();
            }
            addEntry(e);
        }
    }

    /** Position scrollbar inside widget bounds (see ProfileSelectionListWidget). */
    @Override
    protected int scrollBarX() {
        return this.getRight() - 6;
    }

    /** Public accessor for the screen's manual scrollbar-drag handling. */
    public int publicScrollBarX() {
        return scrollBarX();
    }

    public boolean hasSelectedItem() {
        return !this.children().isEmpty();
    }

    public void renderPendingTooltip(GuiGraphicsExtractor context) {
        if (pendingTooltip != null && !pendingTooltip.isEmpty()) {
            Font tr = Minecraft.getInstance().font;
            context.setTooltipForNextFrame(tr, pendingTooltip, java.util.Optional.<net.minecraft.world.inventory.tooltip.TooltipComponent>empty(), pendingTooltipX, pendingTooltipY);
            pendingTooltip = null;
        }
    }

    @Override
    public boolean keyPressed(KeyEvent keyInput) {
        int keyCode = keyInput.key();
        if (keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_UP) {
            scrollByEntry(-1);
            return true;
        }
        if (keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_DOWN) {
            scrollByEntry(1);
            return true;
        }
        return super.keyPressed(keyInput);
    }

    private void scrollByEntry(int delta) {
        // Scroll the list by one entry in the given direction.
        double newScroll = this.scrollAmount() + delta * this.defaultEntryHeight;
        newScroll = Math.max(0, Math.min(this.maxScrollAmount(), newScroll));
        this.setScrollAmount(newScroll);
        SoundManager sm = Minecraft.getInstance().getSoundManager();
        sm.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 0.7F));
    }

    public class Entry extends ObjectSelectionList.Entry<Entry> {
        public final Option option;
        private boolean renaming = false;
        private EditBox renameField;
        private Button okButton;
        private Button renameButton;
        private Button copyButton;
        private Button deleteButton;
        private Button bindButton;

        public Entry(Option o) {
            this.option = o;
        }

        public void enterRenameMode() {
            this.renaming = true;
        }

        private void buildWidgets(int rowX, int rowY, int rowWidth) {
            if (renaming) {
                if (renameField == null) {
                    renameField = new EditBox(Minecraft.getInstance().font,
                            rowX, rowY + 1, 145, 18, Component.literal(""));
                    renameField.setMaxLength(32);
                    renameField.setValue(option.displayName);
                    renameField.setFocused(true);
                } else {
                    renameField.setX(rowX);
                    renameField.setY(rowY + 1);
                }
                if (okButton == null) {
                    okButton = Button.builder(Component.literal("OK"), b -> {
                        String newName = renameField.getValue().trim();
                        if (!newName.isEmpty() && !newName.equals(option.displayName)) {
                            if (onRenameConfirmed != null
                                    && onRenameConfirmed.confirm(option.key, newName)) {
                                renamingKey = null;
                            }
                        } else {
                            renamingKey = null;
                            if (onRenameRequested != null) onRenameRequested.accept(null);
                        }
                    }).pos(rowX + 150, rowY).size(40, 20).build();
                } else {
                    okButton.setX(rowX + 150);
                    okButton.setY(rowY);
                }
            } else {
                renameField = null;
                okButton = null;

                int btnY = rowY;
                int btnGap = 4;
                int rightX = rowX + rowWidth;

                // Delete button (only if not built-in)
                if (!option.isBuiltIn) {
                    int dbX = rightX - 20;
                    if (deleteButton == null) {
                        deleteButton = Button.builder(
                                Component.literal("\u2715").withStyle(ChatFormatting.RED), b -> {
                                    if (onDeleteRequested != null) onDeleteRequested.accept(option.key);
                                })
                                .pos(dbX, btnY).size(20, 20)
                                .tooltip(Tooltip.create(Component.translatable("options.namedloot.tooltip.delete_profile")))
                                .build();
                    } else {
                        deleteButton.setX(dbX);
                        deleteButton.setY(btnY);
                    }
                    rightX = dbX - btnGap;
                } else {
                    deleteButton = null;
                }

                // Copy button
                int cbX = rightX - 40;
                if (copyButton == null) {
                    copyButton = Button.builder(
                            Component.literal("Copy"), b -> {
                                if (onCopyRequested != null) onCopyRequested.accept(option.key);
                            }).pos(cbX, btnY).size(40, 20).build();
                } else {
                    copyButton.setX(cbX);
                    copyButton.setY(btnY);
                }
                rightX = cbX - btnGap;

                // Rename button
                int rbX = rightX - 50;
                if (renameButton == null) {
                    renameButton = Button.builder(
                            Component.literal("Rename"), b -> {
                                renamingKey = option.key;
                                if (onRenameRequested != null) onRenameRequested.accept(option.key);
                            }).pos(rbX, btnY).size(50, 20).build();
                } else {
                    renameButton.setX(rbX);
                    renameButton.setY(btnY);
                }
                rightX = rbX - btnGap;

                // Bind/Unbind button (only if in a world)
                if (inWorld) {
                    int bbX = rightX - 50;
                    String bbLabel = option.isBoundToCurrentWorld ? "Unbind" : "Bind";
                    if (bindButton == null) {
                        bindButton = Button.builder(
                                Component.literal(bbLabel), b -> {
                                    if (onToggleBinding != null) onToggleBinding.accept(option.key);
                                }).pos(bbX, btnY).size(50, 20).build();
                    } else {
                        // Recreate label text (state may have changed)
                        bindButton.setMessage(Component.literal(bbLabel));
                        bindButton.setX(bbX);
                        bindButton.setY(btnY);
                    }
                    rightX = bbX - btnGap;
                } else {
                    bindButton = null;
                }
            }
        }

        @Override
        public void extractContent(GuiGraphicsExtractor context, int mouseX, int mouseY,
                           boolean hovered, float delta) {
            Font tr = Minecraft.getInstance().font;
            int x = this.getX();
            int entryWidth = this.getWidth();
            int entryHeight = 24;
            int rowY = this.getY();

            if (hovered) {
                context.fill(x, rowY, x + entryWidth, rowY + entryHeight, 0x22FFFFFF);
            }

            buildWidgets(x, rowY, entryWidth);

            if (renaming) {
                renameField.extractRenderState(context, mouseX, mouseY, delta);
                okButton.extractRenderState(context, mouseX, mouseY, delta);
            } else {
                // Build label with status icons
                MutableComponent label = Component.literal("");
                if (option.isActive) {
                    label.append(Component.literal("\u25B6 ").withStyle(ChatFormatting.GREEN));   // ▶
                } else if (option.isDefault) {
                    label.append(Component.literal("\u2605 ").withStyle(ChatFormatting.GOLD));    // ★
                } else {
                    label.append(Component.literal("\u2022 ").withStyle(ChatFormatting.GRAY));    // •
                }

                // Calculate available width for the name (before the buttons)
                // Buttons start at the leftmost button's X position.
                // We find the leftmost button's X from buildWidgets.
                int nameStartX = x + 4;
                int nameEndX = x + entryWidth; // fallback
                if (bindButton != null) nameEndX = bindButton.getX();
                else if (renameButton != null) nameEndX = renameButton.getX();
                else if (copyButton != null) nameEndX = copyButton.getX();
                else if (deleteButton != null) nameEndX = deleteButton.getX();
                // Subtract space for status icon + gap
                int iconWidth = tr.width("\u25B6 "); // approximate
                int availableWidth = nameEndX - nameStartX - iconWidth - 8; // 8px padding

                // Build the full name string (with optional " (built-in)" and " [bound]")
                StringBuilder fullName = new StringBuilder(option.displayName);
                if (option.isBuiltIn) {
                    fullName.append(" (built-in)");
                }
                if (option.isBoundToCurrentWorld) {
                    fullName.append(" [bound]");
                }

                // Truncate to fit available width
                String trimmed = tr.plainSubstrByWidth(fullName.toString(), Math.max(availableWidth, 20));
                // Add ellipsis if truncated
                if (!trimmed.equals(fullName.toString()) && trimmed.length() > 3) {
                    trimmed = tr.plainSubstrByWidth(trimmed + "...", Math.max(availableWidth, 20));
                    // If the "..." version is shorter, use it; otherwise just use trimmed without "..."
                    if (tr.width(trimmed) > availableWidth) {
                        trimmed = tr.plainSubstrByWidth(fullName.toString(), Math.max(availableWidth, 20));
                    }
                }

                label.append(Component.literal(trimmed));
                if (option.isBoundToCurrentWorld && trimmed.contains("[bound]")) {
                    // Color the [bound] tag
                    // (Already part of the string; we can't easily color a substring
                    // in a single Component.literal, so we leave it uncolored.)
                }

                context.text(tr, label, nameStartX, rowY + (entryHeight - tr.lineHeight) / 2, 0xFFFFFFFF);

                // Render action buttons on the right
                if (bindButton != null) bindButton.extractRenderState(context, mouseX, mouseY, delta);
                if (renameButton != null) renameButton.extractRenderState(context, mouseX, mouseY, delta);
                if (copyButton != null) copyButton.extractRenderState(context, mouseX, mouseY, delta);
                if (deleteButton != null) deleteButton.extractRenderState(context, mouseX, mouseY, delta);

                // Tooltip on hover — use List<Text> for multi-line tooltip
                if (hovered) {
                    java.util.List<Component> tooltipLines = new java.util.ArrayList<>();
                    // Always show the full name (in case it was truncated)
                    tooltipLines.add(Component.literal(option.displayName).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
                    if (option.isDefault) {
                        tooltipLines.add(Component.literal("Default profile (used when no binding matches)").withStyle(ChatFormatting.GOLD));
                    } else {
                        tooltipLines.add(Component.literal("Click name to set as default").withStyle(ChatFormatting.GRAY));
                    }
                    if (option.isActive) {
                        tooltipLines.add(Component.literal("Currently active in this world/server").withStyle(ChatFormatting.GREEN));
                    }
                    if (option.isBoundToCurrentWorld) {
                        tooltipLines.add(Component.literal("Bound to current world").withStyle(ChatFormatting.AQUA));
                    }
                    if (option.isBuiltIn) {
                        tooltipLines.add(Component.literal("Built-in profile (cannot delete)").withStyle(ChatFormatting.DARK_GRAY));
                    }
                    ProfileManagementListWidget.this.pendingTooltip = tooltipLines;
                    ProfileManagementListWidget.this.pendingTooltipX = mouseX;
                    ProfileManagementListWidget.this.pendingTooltipY = mouseY;
                }
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent click, boolean quickAction) {
            double mouseX = click.x();
            double mouseY = click.y();
            int button = click.button();
            // CRITICAL: Only handle clicks that are actually ON this entry.
            // Without this, scrollbar clicks get captured by entries and break
            // the list widget's scrollbar drag handling.
            if (!this.isMouseOver(mouseX, mouseY)) {
                return false;
            }
            if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
                // Mark this list as last-interacted (for arrow-key dispatch)
                if (ProfileManagementListWidget.this.onInteract != null) {
                    ProfileManagementListWidget.this.onInteract.run();
                }
                // Dispatch to child widgets (rename field / buttons)
                if (renaming) {
                    if (renameField != null && renameField.mouseClicked(click, quickAction)) return true;
                    if (okButton != null && okButton.mouseClicked(click, quickAction)) return true;
                } else {
                    if (bindButton != null && bindButton.mouseClicked(click, quickAction)) return true;
                    if (renameButton != null && renameButton.mouseClicked(click, quickAction)) return true;
                    if (copyButton != null && copyButton.mouseClicked(click, quickAction)) return true;
                    if (deleteButton != null && deleteButton.mouseClicked(click, quickAction)) return true;
                    // Click on the name area (left side, not on any button) = set as default
                    if (!option.isDefault && onSetDefault != null) {
                        onSetDefault.accept(option.key);
                        SoundManager sm = Minecraft.getInstance().getSoundManager();
                        sm.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F));
                        return true;
                    }
                }
            }
            return super.mouseClicked(click, quickAction);
        }

        @Override
        public boolean keyPressed(KeyEvent keyInput) {
        int keyCode = keyInput.key();
            if (renaming && renameField != null && renameField.keyPressed(keyInput)) {
                return true;
            }
            if (renaming && keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN) {
                if (okButton != null) onRenameConfirmed.confirm(option.key, renameField.getValue().trim());
                return true;
            }
            if (renaming && keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
                renamingKey = null;
                if (onRenameRequested != null) onRenameRequested.accept(null);
                return true;
            }
            return super.keyPressed(keyInput);
        }

        @Override
        public boolean charTyped(CharacterEvent charInput) {
        char codePoint = (char) charInput.codepoint();
            if (renaming && renameField != null && renameField.charTyped(charInput)) {
                return true;
            }
            return super.charTyped(charInput);
        }

        @Override
        public Component getNarration() {
            return Component.literal(option.displayName);
        }
    }
}
