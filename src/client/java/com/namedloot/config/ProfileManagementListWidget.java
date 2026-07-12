package com.namedloot.config;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.AlwaysSelectedEntryListWidget;
import net.minecraft.client.gui.Click;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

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
public class ProfileManagementListWidget extends AlwaysSelectedEntryListWidget<ProfileManagementListWidget.Entry> {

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
    private java.util.List<Text> pendingTooltip = null;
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

    public ProfileManagementListWidget(MinecraftClient client,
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
    protected int getScrollbarX() {
        return this.getRight() - 6;
    }

    /** Public accessor for the screen's manual scrollbar-drag handling. */
    public int publicGetScrollbarX() {
        return getScrollbarX();
    }

    public boolean hasSelectedItem() {
        return !this.children().isEmpty();
    }

    public void renderPendingTooltip(DrawContext context) {
        if (pendingTooltip != null && !pendingTooltip.isEmpty()) {
            TextRenderer tr = MinecraftClient.getInstance().textRenderer;
            context.drawTooltip(tr, pendingTooltip, pendingTooltipX, pendingTooltipY);
            pendingTooltip = null;
        }
    }

    @Override
    public boolean keyPressed(KeyInput keyInput) {
        int keyCode = keyInput.key();
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_UP) {
            scrollByEntry(-1);
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN) {
            scrollByEntry(1);
            return true;
        }
        return super.keyPressed(keyInput);
    }

    private void scrollByEntry(int delta) {
        // Scroll the list by one entry in the given direction.
        double newScroll = this.getScrollY() + delta * this.itemHeight;
        newScroll = Math.max(0, Math.min(this.getMaxScrollY(), newScroll));
        this.setScrollY(newScroll);
        SoundManager sm = MinecraftClient.getInstance().getSoundManager();
        sm.play(PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), 0.7F));
    }

    public class Entry extends AlwaysSelectedEntryListWidget.Entry<Entry> {
        public final Option option;
        private boolean renaming = false;
        private TextFieldWidget renameField;
        private ButtonWidget okButton;
        private ButtonWidget renameButton;
        private ButtonWidget copyButton;
        private ButtonWidget deleteButton;
        private ButtonWidget bindButton;

        public Entry(Option o) {
            this.option = o;
        }

        public void enterRenameMode() {
            this.renaming = true;
        }

        private void buildWidgets(int rowX, int rowY, int rowWidth) {
            if (renaming) {
                if (renameField == null) {
                    renameField = new TextFieldWidget(MinecraftClient.getInstance().textRenderer,
                            rowX, rowY + 1, 145, 18, Text.literal(""));
                    renameField.setMaxLength(32);
                    renameField.setText(option.displayName);
                    renameField.setFocused(true);
                } else {
                    renameField.setX(rowX);
                    renameField.setY(rowY + 1);
                }
                if (okButton == null) {
                    okButton = ButtonWidget.builder(Text.literal("OK"), b -> {
                        String newName = renameField.getText().trim();
                        if (!newName.isEmpty() && !newName.equals(option.displayName)) {
                            if (onRenameConfirmed != null
                                    && onRenameConfirmed.confirm(option.key, newName)) {
                                renamingKey = null;
                            }
                        } else {
                            renamingKey = null;
                            if (onRenameRequested != null) onRenameRequested.accept(null);
                        }
                    }).dimensions(rowX + 150, rowY, 40, 20).build();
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
                        deleteButton = ButtonWidget.builder(
                                Text.literal("\u2715").formatted(Formatting.RED), b -> {
                                    if (onDeleteRequested != null) onDeleteRequested.accept(option.key);
                                })
                                .dimensions(dbX, btnY, 20, 20)
                                .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.delete_profile")))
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
                    copyButton = ButtonWidget.builder(
                            Text.literal("Copy"), b -> {
                                if (onCopyRequested != null) onCopyRequested.accept(option.key);
                            }).dimensions(cbX, btnY, 40, 20).build();
                } else {
                    copyButton.setX(cbX);
                    copyButton.setY(btnY);
                }
                rightX = cbX - btnGap;

                // Rename button
                int rbX = rightX - 50;
                if (renameButton == null) {
                    renameButton = ButtonWidget.builder(
                            Text.literal("Rename"), b -> {
                                renamingKey = option.key;
                                if (onRenameRequested != null) onRenameRequested.accept(option.key);
                            }).dimensions(rbX, btnY, 50, 20).build();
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
                        bindButton = ButtonWidget.builder(
                                Text.literal(bbLabel), b -> {
                                    if (onToggleBinding != null) onToggleBinding.accept(option.key);
                                }).dimensions(bbX, btnY, 50, 20).build();
                    } else {
                        // Recreate label text (state may have changed)
                        bindButton.setMessage(Text.literal(bbLabel));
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
        public void render(DrawContext context, int mouseX, int mouseY,
                           boolean hovered, float delta) {
            TextRenderer tr = MinecraftClient.getInstance().textRenderer;
            int x = this.getX();
            int entryWidth = this.getWidth();
            int entryHeight = 24;
            int rowY = this.getY();

            if (hovered) {
                context.fill(x, rowY, x + entryWidth, rowY + entryHeight, 0x22FFFFFF);
            }

            buildWidgets(x, rowY, entryWidth);

            if (renaming) {
                renameField.render(context, mouseX, mouseY, delta);
                okButton.render(context, mouseX, mouseY, delta);
            } else {
                // Build label with status icons
                MutableText label = Text.literal("");
                if (option.isActive) {
                    label.append(Text.literal("\u25B6 ").formatted(Formatting.GREEN));   // ▶
                } else if (option.isDefault) {
                    label.append(Text.literal("\u2605 ").formatted(Formatting.GOLD));    // ★
                } else {
                    label.append(Text.literal("\u2022 ").formatted(Formatting.GRAY));    // •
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
                int iconWidth = tr.getWidth("\u25B6 "); // approximate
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
                String trimmed = tr.trimToWidth(fullName.toString(), Math.max(availableWidth, 20));
                // Add ellipsis if truncated
                if (!trimmed.equals(fullName.toString()) && trimmed.length() > 3) {
                    trimmed = tr.trimToWidth(trimmed + "...", Math.max(availableWidth, 20));
                    // If the "..." version is shorter, use it; otherwise just use trimmed without "..."
                    if (tr.getWidth(trimmed) > availableWidth) {
                        trimmed = tr.trimToWidth(fullName.toString(), Math.max(availableWidth, 20));
                    }
                }

                label.append(Text.literal(trimmed));
                if (option.isBoundToCurrentWorld && trimmed.contains("[bound]")) {
                    // Color the [bound] tag
                    // (Already part of the string; we can't easily color a substring
                    // in a single Text.literal, so we leave it uncolored.)
                }

                context.drawTextWithShadow(tr, label, nameStartX, rowY + (entryHeight - tr.fontHeight) / 2, 0xFFFFFFFF);

                // Render action buttons on the right
                if (bindButton != null) bindButton.render(context, mouseX, mouseY, delta);
                if (renameButton != null) renameButton.render(context, mouseX, mouseY, delta);
                if (copyButton != null) copyButton.render(context, mouseX, mouseY, delta);
                if (deleteButton != null) deleteButton.render(context, mouseX, mouseY, delta);

                // Tooltip on hover — use List<Text> for multi-line tooltip
                if (hovered) {
                    java.util.List<Text> tooltipLines = new java.util.ArrayList<>();
                    // Always show the full name (in case it was truncated)
                    tooltipLines.add(Text.literal(option.displayName).formatted(Formatting.WHITE, Formatting.BOLD));
                    if (option.isDefault) {
                        tooltipLines.add(Text.literal("Default profile (used when no binding matches)").formatted(Formatting.GOLD));
                    } else {
                        tooltipLines.add(Text.literal("Click name to set as default").formatted(Formatting.GRAY));
                    }
                    if (option.isActive) {
                        tooltipLines.add(Text.literal("Currently active in this world/server").formatted(Formatting.GREEN));
                    }
                    if (option.isBoundToCurrentWorld) {
                        tooltipLines.add(Text.literal("Bound to current world").formatted(Formatting.AQUA));
                    }
                    if (option.isBuiltIn) {
                        tooltipLines.add(Text.literal("Built-in profile (cannot delete)").formatted(Formatting.DARK_GRAY));
                    }
                    ProfileManagementListWidget.this.pendingTooltip = tooltipLines;
                    ProfileManagementListWidget.this.pendingTooltipX = mouseX;
                    ProfileManagementListWidget.this.pendingTooltipY = mouseY;
                }
            }
        }

        @Override
        public boolean mouseClicked(Click click, boolean quickAction) {
            double mouseX = click.x();
            double mouseY = click.y();
            int button = click.button();
            // CRITICAL: Only handle clicks that are actually ON this entry.
            // Without this, scrollbar clicks get captured by entries and break
            // the list widget's scrollbar drag handling.
            if (!this.isMouseOver(mouseX, mouseY)) {
                return false;
            }
            if (button == 0) {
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
                        SoundManager sm = MinecraftClient.getInstance().getSoundManager();
                        sm.play(PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F));
                        return true;
                    }
                }
            }
            return super.mouseClicked(click, quickAction);
        }

        @Override
        public boolean keyPressed(KeyInput keyInput) {
        int keyCode = keyInput.key();
            if (renaming && renameField != null && renameField.keyPressed(keyInput)) {
                return true;
            }
            if (renaming && keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER) {
                if (okButton != null) onRenameConfirmed.confirm(option.key, renameField.getText().trim());
                return true;
            }
            if (renaming && keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
                renamingKey = null;
                if (onRenameRequested != null) onRenameRequested.accept(null);
                return true;
            }
            return super.keyPressed(keyInput);
        }

        @Override
        public boolean charTyped(CharInput charInput) {
        char codePoint = (char) charInput.codepoint();
            if (renaming && renameField != null && renameField.charTyped(charInput)) {
                return true;
            }
            return super.charTyped(charInput);
        }

        @Override
        public Text getNarration() {
            return Text.literal(option.displayName);
        }
    }
}
