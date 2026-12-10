package com.namedloot.config;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;

import java.util.List;
import java.util.function.Consumer;

/**
 * A proper Minecraft {@link ObjectSelectionList} for selecting one
 * item from a list of named options.
 *
 * <p>Scrollbar drag and mouse-wheel scroll are handled entirely by the vanilla
 * {@code ContainerWidget} / {@code ScrollableWidget} base classes — this class
 * does NOT override {@code mouseClicked} / {@code mouseDragged} /
 * {@code mouseReleased} so that the vanilla scrollbar drag logic works
 * correctly.</p>
 *
 * <p>Arrow-key navigation (Up/Down) is handled via {@link #keyPressed}.</p>
 *
 * <p>Hover tooltips are captured during {@code Entry.render} and drawn outside
 * the scissor area by the screen (see {@link #renderPendingTooltip}).</p>
 */
public class ProfileSelectionListWidget extends ObjectSelectionList<ProfileSelectionListWidget.Entry> {

    public static class Option {
        public final String key;
        public final String displayName;
        public boolean isActive;
        public boolean isDefault;
        public boolean isSelected;
        public String tooltip;

        public Option(String key, String displayName) {
            this.key = key;
            this.displayName = displayName;
        }
    }

    private final Consumer<String> onSelectionChange;

    /** Identifier used by the screen to save/restore scroll position across init(). */
    private String listId;

    /** Callback invoked when the user clicks an entry — used by the screen to mark this list as "last interacted". */
    private Runnable onInteract;
    public void setOnInteract(Runnable r) { this.onInteract = r; }

    /** Hovered entry's tooltip text (set during render, drawn outside scissor). */
    private Component pendingTooltip = null;
    private int pendingTooltipX = 0;
    private int pendingTooltipY = 0;

    public ProfileSelectionListWidget(Minecraft client,
                                      int width, int height, int top,
                                      int itemHeight,
                                      Consumer<String> onSelectionChange) {
        super(client, width, height, top, itemHeight);
        this.onSelectionChange = onSelectionChange;
    }

    public void setListId(String id) { this.listId = id; }
    public String getListId() { return listId; }

    public void setOptions(List<Option> options) {
        clearEntries();
        for (Option o : options) {
            addEntry(new Entry(o));
        }
    }

    /**
     * Position the scrollbar INSIDE the widget bounds. Vanilla's default
     * {@code scrollBarX()} returns {@code getRowRight() + 8}, where
     * {@code getRowRight()} uses the hardcoded {@code getRowWidth() = 220}.
     * For a 200px-wide widget, that puts the scrollbar 20px PAST the right
     * edge — outside {@code isMouseOver()} bounds.
     */
    @Override
    protected int scrollBarX() {
        return this.getRight() - 6;
    }

    /** Public accessor for the screen's manual scrollbar-drag handling. */
    public int publicScrollBarX() {
        return scrollBarX();
    }

    /** Returns true if any entry is currently selected. */
    public boolean hasSelectedItem() {
        for (Entry e : this.children()) {
            if (e.option.isSelected) return true;
        }
        return false;
    }

    /**
     * Render the tooltip captured during {@link Entry#extractContent} outside the
     * scissor area so it isn't clipped.
     */
    public void renderPendingTooltip(GuiGraphicsExtractor context) {
        if (pendingTooltip != null) {
            Font tr = Minecraft.getInstance().font;
            context.setTooltipForNextFrame(pendingTooltip, pendingTooltipX, pendingTooltipY);
            pendingTooltip = null;
        }
    }

    // ================================================================
    //  Arrow key navigation
    // ================================================================

    @Override
    public boolean keyPressed(KeyEvent keyInput) {
        int keyCode = keyInput.key();
        if (keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_UP) {
            moveSelection(-1);
            return true;
        }
        if (keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_DOWN) {
            moveSelection(1);
            return true;
        }
        return super.keyPressed(keyInput);
    }

    private void moveSelection(int delta) {
        List<Entry> entries = this.children();
        if (entries.isEmpty()) return;

        int currentIdx = -1;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).option.isSelected) {
                currentIdx = i;
                break;
            }
        }

        int newIdx = Math.max(0, Math.min(entries.size() - 1, currentIdx + delta));
        if (newIdx == currentIdx) return;

        for (Entry e : entries) {
            e.option.isSelected = false;
        }
        Entry newEntry = entries.get(newIdx);
        newEntry.option.isSelected = true;

        // Scroll the list so the new entry is visible
        this.scrollToEntry(newEntry);

        // Mark this list as the last-interacted one (for arrow-key dispatch)
        if (this.onInteract != null) {
            this.onInteract.run();
        }

        if (onSelectionChange != null) {
            onSelectionChange.accept(newEntry.option.key);
        }

        SoundManager sm = Minecraft.getInstance().getSoundManager();
        sm.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F, 0.25F));
    }

    // ================================================================
    //  Entry class
    // ================================================================

    public class Entry extends ObjectSelectionList.Entry<Entry> {
        public final Option option;

        public Entry(Option o) {
            this.option = o;
        }

        @Override
        public void extractContent(GuiGraphicsExtractor context, boolean hovered) {
            final int mouseX = context.mouseX();
            final int mouseY = context.mouseY();
            Font tr = Minecraft.getInstance().font;
            int x = this.getX();
            int entryWidth = this.getWidth();
            int entryHeight = 18;
            int rowY = this.getY();

            boolean selected = option.isSelected;
            if (selected) {
                context.fill(x, rowY, x + entryWidth, rowY + entryHeight, 0x66FFFFFF);
            } else if (hovered) {
                context.fill(x, rowY, x + entryWidth, rowY + entryHeight, 0x33FFFFFF);
            }

            MutableComponent label = Component.literal("");
            if (option.isActive) {
                label.append(Component.literal("\u25B6 ").withStyle(ChatFormatting.GREEN));
            } else if (option.isDefault) {
                label.append(Component.literal("\u2605 ").withStyle(ChatFormatting.GOLD));
            } else {
                label.append(Component.literal("\u2022 ").withStyle(ChatFormatting.GRAY));
            }
            label.append(Component.literal(option.displayName));
            if (selected) {
                label.append(Component.literal("  \u2713").withStyle(ChatFormatting.AQUA));
            }

            int textY = rowY + (entryHeight - tr.lineHeight) / 2;
            int textX = x + 6;
            context.text(tr, label, textX, textY, 0xFFFFFFFF);

            // Capture tooltip — drawn outside scissor by renderPendingTooltip()
            if (hovered && option.tooltip != null && !option.tooltip.isEmpty()) {
                ProfileSelectionListWidget.this.pendingTooltip =
                        Component.literal(option.tooltip).withStyle(ChatFormatting.GRAY);
                ProfileSelectionListWidget.this.pendingTooltipX = mouseX;
                ProfileSelectionListWidget.this.pendingTooltipY = mouseY;
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent click, boolean quickAction) {
            double mouseX = click.x();
            double mouseY = click.y();
            int button = click.button();
            // CRITICAL: Only handle clicks that are actually ON this entry.
            // Without this check, this method returns true for any left-click
            // anywhere in the list (including on the scrollbar), which causes
            // the screen to set THIS ENTRY as the focused/dragging element
            // instead of the list widget. That breaks scrollbar drag because
            // ParentElement.mouseDragged only dispatches to getFocused().
            if (!this.isMouseOver(mouseX, mouseY)) {
                return false;
            }
            if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
                for (Entry e : ProfileSelectionListWidget.this.children()) {
                    e.option.isSelected = (e == this);
                }
                // Mark this list as the last-interacted one (for arrow-key dispatch)
                if (ProfileSelectionListWidget.this.onInteract != null) {
                    ProfileSelectionListWidget.this.onInteract.run();
                }
                if (onSelectionChange != null) {
                    onSelectionChange.accept(option.key);
                }
                SoundManager sm = Minecraft.getInstance().getSoundManager();
                sm.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F, 0.25F));
                return true;
            }
            return super.mouseClicked(click, quickAction);
        }

        @Override
        public Component getNarration() {
            return Component.literal(option.displayName);
        }
    }
}
