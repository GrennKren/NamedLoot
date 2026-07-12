package com.namedloot.config;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.AlwaysSelectedEntryListWidget;
import net.minecraft.client.gui.Click;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.List;
import java.util.function.Consumer;

/**
 * A proper Minecraft {@link AlwaysSelectedEntryListWidget} for selecting one
 * condition type.
 *
 * <p>Scrollbar drag and mouse-wheel scroll are handled entirely by the vanilla
 * {@code ContainerWidget} / {@code ScrollableWidget} base classes.</p>
 *
 * <p>Arrow-key navigation (Up/Down) is handled via {@link #keyPressed}.</p>
 *
 * <p>Hover tooltips are captured during {@code Entry.render} and drawn outside
 * the scissor area by the screen (see {@link #renderPendingTooltip}).</p>
 */
public class ConditionSelectionListWidget extends AlwaysSelectedEntryListWidget<ConditionSelectionListWidget.Entry> {

    private final Consumer<String> onSelectionChange;

    /** Identifier used by the screen to save/restore scroll position across init(). */
    private String listId;

    /** Callback invoked when the user clicks an entry — used by the screen to mark this list as "last interacted". */
    private Runnable onInteract;
    public void setOnInteract(Runnable r) { this.onInteract = r; }

    /** Hovered entry's tooltip text (set during render, drawn outside scissor). */
    private Text pendingTooltip = null;
    private int pendingTooltipX = 0;
    private int pendingTooltipY = 0;

    public ConditionSelectionListWidget(MinecraftClient client,
                                        int width, int height, int top,
                                        int itemHeight,
                                        Consumer<String> onSelectionChange) {
        super(client, width, height, top, itemHeight);
        this.onSelectionChange = onSelectionChange;
    }

    public void setListId(String id) { this.listId = id; }
    public String getListId() { return listId; }

    public void setOptions(List<String> options, String selected) {
        clearEntries();
        for (String opt : options) {
            addEntry(new Entry(opt, opt.equals(selected)));
        }
    }

    /**
     * Position the scrollbar INSIDE the widget bounds. See
     * {@link ProfileSelectionListWidget#getScrollbarX()} for full explanation.
     */
    @Override
    protected int getScrollbarX() {
        return this.getRight() - 6;
    }

    /** Public accessor for the screen's manual scrollbar-drag handling. */
    public int publicGetScrollbarX() {
        return getScrollbarX();
    }

    /** Returns true if any entry is currently selected. */
    public boolean hasSelectedItem() {
        for (Entry e : this.children()) {
            if (e.selected) return true;
        }
        return false;
    }

    /** Returns a hint/placeholder string for the value field, based on condition type. */
    public static String conditionValueHint(String condition) {
        return switch (condition) {
            case "Contains" -> "Item name text, e.g. Diamond";
            case "Count <", "Count >", "Count =" -> "A number, e.g. 64";
            case "Has Enchantment (with Level)" -> "Enchant name (optional), e.g. Sharpness";
            case "Has Enchantment" -> "Enchant ID or name, e.g. minecraft:sharpness or Sharpness";
            case "Enchant Level >=" -> "Minimum level, e.g. 5";
            case "Has Any Enchantment" -> "(no value needed)";
            case "Rarity Is" -> "COMMON, UNCOMMON, RARE, or EPIC";
            case "Item ID Is" -> "Full item ID, e.g. minecraft:diamond_sword";
            case "Item ID Contains" -> "Partial item ID, e.g. diamond";
            default -> "";
        };
    }

    /**
     * Render the tooltip captured during {@link Entry#render} outside the
     * scissor area so it isn't clipped.
     */
    public void renderPendingTooltip(DrawContext context) {
        if (pendingTooltip != null) {
            TextRenderer tr = MinecraftClient.getInstance().textRenderer;
            context.drawTooltip(tr, pendingTooltip, pendingTooltipX, pendingTooltipY);
            pendingTooltip = null;
        }
    }

    // ================================================================
    //  Arrow key navigation
    // ================================================================

    @Override
    public boolean keyPressed(KeyInput keyInput) {
        int keyCode = keyInput.key();
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_UP) {
            moveSelection(-1);
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN) {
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
            if (entries.get(i).selected) {
                currentIdx = i;
                break;
            }
        }

        int newIdx = Math.max(0, Math.min(entries.size() - 1, currentIdx + delta));
        if (newIdx == currentIdx) return;

        for (Entry e : entries) {
            e.selected = false;
        }
        Entry newEntry = entries.get(newIdx);
        newEntry.selected = true;

        // Scroll the list so the new entry is visible
        this.scrollTo(newEntry);

        // Mark this list as the last-interacted one (for arrow-key dispatch)
        if (this.onInteract != null) {
            this.onInteract.run();
        }

        if (onSelectionChange != null) {
            onSelectionChange.accept(newEntry.condition);
        }

        SoundManager sm = MinecraftClient.getInstance().getSoundManager();
        sm.play(PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F));
    }

    // ================================================================
    //  Entry class
    // ================================================================

    public class Entry extends AlwaysSelectedEntryListWidget.Entry<Entry> {
        public final String condition;
        public boolean selected;

        public Entry(String condition, boolean selected) {
            this.condition = condition;
            this.selected = selected;
        }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY,
                           boolean hovered, float delta) {
            TextRenderer tr = MinecraftClient.getInstance().textRenderer;
            int x = this.getX();
            int entryWidth = this.getWidth();
            int entryHeight = 18;
            int rowY = this.getY();

            if (selected) {
                context.fill(x, rowY, x + entryWidth, rowY + entryHeight, 0x66FFFFFF);
            } else if (hovered) {
                context.fill(x, rowY, x + entryWidth, rowY + entryHeight, 0x33FFFFFF);
            }

            MutableText label = Text.literal("");
            label.append(Text.literal("\u2022 ").formatted(Formatting.GRAY));
            label.append(Text.literal(condition).formatted(selected ? Formatting.AQUA : Formatting.WHITE));

            int textY = rowY + (entryHeight - tr.fontHeight) / 2;
            int textX = x + 6;
            context.drawTextWithShadow(tr, label, textX, textY, 0xFFFFFFFF);

            // Capture tooltip — drawn outside scissor by renderPendingTooltip()
            if (hovered) {
                String hint = conditionValueHint(condition);
                if (hint != null && !hint.isEmpty()) {
                    MutableText tooltip = Text.literal("Value: ").formatted(Formatting.GOLD)
                            .append(Text.literal(hint).formatted(Formatting.GRAY));
                    ConditionSelectionListWidget.this.pendingTooltip = tooltip;
                    ConditionSelectionListWidget.this.pendingTooltipX = mouseX;
                    ConditionSelectionListWidget.this.pendingTooltipY = mouseY;
                }
            }
        }

        @Override
        public boolean mouseClicked(Click click, boolean quickAction) {
            double mouseX = click.x();
            double mouseY = click.y();
            int button = click.button();
            // CRITICAL: Only handle clicks that are actually ON this entry.
            // Without this check, scrollbar clicks would be captured by entries
            // and break the list widget's scrollbar drag handling.
            if (!this.isMouseOver(mouseX, mouseY)) {
                return false;
            }
            if (button == 0) {
                for (Entry e : ConditionSelectionListWidget.this.children()) {
                    e.selected = (e == this);
                }
                // Mark this list as the last-interacted one (for arrow-key dispatch)
                if (ConditionSelectionListWidget.this.onInteract != null) {
                    ConditionSelectionListWidget.this.onInteract.run();
                }
                if (onSelectionChange != null) {
                    onSelectionChange.accept(condition);
                }
                SoundManager sm = MinecraftClient.getInstance().getSoundManager();
                sm.play(PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F));
                return true;
            }
            return super.mouseClicked(click, quickAction);
        }

        @Override
        public Text getNarration() {
            return Text.literal(condition);
        }
    }
}
