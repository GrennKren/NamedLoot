package com.namedloot.config;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.item.ItemStack;
import com.namedloot.NamedLootClient;
import com.namedloot.WorldRenderEventHandler;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;

import java.util.function.Consumer;

public class NamedLootModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return NamedLootConfigScreen::new;
    }

    public static class NamedLootConfigScreen extends Screen {
        private final Screen parent;
        private TextFieldWidget formatField;

        private int previousHeight;

        // Constants for color preview dimensions
        private static final int PREVIEW_SIZE = 30;
        private static final int PREVIEW_X_OFFSET = 120;

        // Add scrolling variables
        private int scrollOffset = 0;
        private boolean isScrolling = false;
        private int contentHeight = 450; // Approximate height of all content

        private int nameColorLabelYPos;
        private int countColorLabelYPos;
        private int textFormatLabelYPos;
        private int formatDescriptionYPos;

        private static final int SECTION_TITLE_COLOR = 0xFFFFAA00;
        private static final int SECTION_SEPARATOR_COLOR = 0x66FFFFFF;

        private boolean needsInlineColorReference = false;

        // 0: Default, 1: Advanced, 2: Profiles
        private int currentTab = 0;

        /** Key (in CONFIG.profiles) of the profile currently being edited in Default/Advanced tabs. */
        private String editingProfileKey;

        /** Text field for adding/renaming profiles in the Profiles tab. */
        private TextFieldWidget profileNameField;
        /** Text field for renaming a specific profile (one at a time). */
        private TextFieldWidget renameField;
        /** Profile key currently being renamed (null = none). */
        private String renamingKey = null;

        /** List of all condition types. "Has Enchantment" and "Enchant Level >="
         *  are merged into "Has Enchantment (with Level)" which has two value fields. */
        private static final String[] CONDITION_TYPES = {
                "Contains",
                "Count <", "Count >", "Count =",
                "Has Enchantment (with Level)",
                "Has Any Enchantment",
                "Rarity Is",
                "Item ID Is", "Item ID Contains"
        };

        public NamedLootConfigScreen(Screen parent) {
            super(Text.translatable("text.namedloot.config"));
            this.parent = parent;
        }

        /** Resolve which profile is being edited – defaults to active profile on first open. */
        private String resolveEditingKey() {
            if (editingProfileKey == null || !NamedLootClient.CONFIG.profiles.containsKey(editingProfileKey)) {
                // Default to active profile's key
                editingProfileKey = findKeyForProfile(NamedLootClient.activeProfile);
                if (editingProfileKey == null) editingProfileKey = NamedLootConfig.DEFAULT_PROFILE_KEY;
            }
            return editingProfileKey;
        }

        private static String findKeyForProfile(NamedLootConfig.Profile p) {
            if (p == null) return null;
            for (Map.Entry<String, NamedLootConfig.Profile> e : NamedLootClient.CONFIG.profiles.entrySet()) {
                if (e.getValue() == p) return e.getKey();
            }
            return null;
        }

        private NamedLootConfig.Profile getEditingProfile() {
            return NamedLootClient.CONFIG.profiles.get(resolveEditingKey());
        }

        /** Saved scroll positions for list widgets, keyed by listId. Preserved across init() calls. */
        private final java.util.Map<String, Double> savedListScrolls = new java.util.HashMap<>();

        /** Tracks which condition lists are expanded (collapsible UI). Keyed by
         *  "cond_{groupStartIndex}_{conditionIndex}". Preserved across init(). */
        private final java.util.Map<String, Boolean> expandedConditions = new java.util.HashMap<>();

        /**
         * The listId of the list widget that the user last interacted with.
         * Used to ensure arrow-key navigation only affects this list, not every
         * list on the screen. We store the ID (not the widget reference) because
         * the widget instance is replaced on every init() rebuild — but the ID
         * survives, and we can look up the current widget by ID.
         */
        private String lastInteractedListId = null;

        /**
         * When non-null, the user is click-dragging the scrollbar of this list
         * widget. We handle scrollbar drag MANUALLY in the screen's
         * mouseClicked/mouseDragged/mouseReleased instead of relying on vanilla's
         * ContainerWidget/ScrollableWidget dispatch chain (which proved
         * unreliable in this screen due to the custom scissor area, custom
         * mouseClicked intercepts, and init() rebuilds).
         */
        private net.minecraft.client.gui.widget.EntryListWidget<?> draggedListScrollbar = null;
        /** Mouse Y at the start of a scrollbar drag, used to calculate delta. */
        private double scrollbarDragStartMouseY = 0;
        /** Scroll position at the start of a scrollbar drag. */
        private double scrollbarDragStartScrollY = 0;

        @Override
        protected void init() {
            // BEFORE clearing children, save scroll positions of all list widgets
            // so they can be restored after rebuild.
            for (var child : this.children()) {
                if (child instanceof ProfileSelectionListWidget pslw && pslw.getListId() != null) {
                    savedListScrolls.put(pslw.getListId(), pslw.getScrollY());
                } else if (child instanceof ConditionSelectionListWidget cslw && cslw.getListId() != null) {
                    savedListScrolls.put(cslw.getListId(), cslw.getScrollY());
                } else if (child instanceof ProfileManagementListWidget pmlw && pmlw.getListId() != null) {
                    savedListScrolls.put(pmlw.getListId(), pmlw.getScrollY());
                }
            }

            if (previousHeight != 0 && previousHeight != this.height) {
                validateScrollOffset();
            }
            previousHeight = this.height;

            this.clearChildren();

            if (currentTab == 0) {
                renderDefaultTab();
            } else if (currentTab == 1) {
                renderAdvancedTab();
            } else {
                renderProfilesTab();
            }

            validateScrollOffset();
        }

        /** Helper: set listId, restore saved scroll, and wire onInteract on a profile list widget. */
        private void setupList(ProfileSelectionListWidget list, String id) {
            list.setListId(id);
            list.setScrollY(savedListScrolls.getOrDefault(id, 0.0));
            list.setOnInteract(() -> this.lastInteractedListId = id);
        }

        /** Helper: set listId, restore saved scroll, and wire onInteract on a condition list widget. */
        private void setupList(ConditionSelectionListWidget list, String id) {
            list.setListId(id);
            list.setScrollY(savedListScrolls.getOrDefault(id, 0.0));
            list.setOnInteract(() -> this.lastInteractedListId = id);
        }

        /** Helper: set listId, restore saved scroll, and wire onInteract on a management list widget. */
        private void setupList(ProfileManagementListWidget list, String id) {
            list.setListId(id);
            list.setScrollY(savedListScrolls.getOrDefault(id, 0.0));
            list.setOnInteract(() -> this.lastInteractedListId = id);
        }

        /**
         * Find the currently-rendered list widget whose listId matches
         * {@link #lastInteractedListId}. Returns null if no match (e.g. the
         * user hasn't interacted with any list yet, or the last-interacted
         * list is on a different tab).
         */
        private net.minecraft.client.gui.widget.EntryListWidget<?> findLastInteractedList() {
            if (lastInteractedListId == null) return null;
            for (var child : this.children()) {
                if (child instanceof ProfileSelectionListWidget pslw
                        && lastInteractedListId.equals(pslw.getListId())) {
                    return pslw;
                } else if (child instanceof ConditionSelectionListWidget cslw
                        && lastInteractedListId.equals(cslw.getListId())) {
                    return cslw;
                } else if (child instanceof ProfileManagementListWidget pmlw
                        && lastInteractedListId.equals(pmlw.getListId())) {
                    return pmlw;
                }
            }
            return null;
        }

        /**
         * Check if (mouseX, mouseY) is on the scrollbar of the given list widget.
         * The scrollbar is a 6px-wide strip at {@code publicGetScrollbarX()}
         * within the widget's vertical bounds.
         */
        private boolean isOnListScrollbar(net.minecraft.client.gui.widget.EntryListWidget<?> list,
                                          double mouseX, double mouseY) {
            if (list == null) return false;
            int sbX;
            if (list instanceof ProfileSelectionListWidget p) sbX = p.publicGetScrollbarX();
            else if (list instanceof ConditionSelectionListWidget c) sbX = c.publicGetScrollbarX();
            else if (list instanceof ProfileManagementListWidget m) sbX = m.publicGetScrollbarX();
            else return false;
            int sbXEnd = sbX + 6;
            return mouseX >= sbX && mouseX <= sbXEnd
                    && mouseY >= list.getY() && mouseY < list.getBottom();
        }

        /**
         * Manually scroll a list widget based on mouse Y position during a
         * scrollbar drag. This calculates the new scroll position proportionally
         * based on where the mouse is within the scrollbar track.
         */
        private void manualScrollList(net.minecraft.client.gui.widget.EntryListWidget<?> list,
                                      double mouseY) {
            // Use reflection-free approach: call protected methods via the widget
            // We need getContentsHeightWithPadding, getMaxScrollY, etc.
            // These are protected, but our list widget subclasses can expose them.
            // For simplicity, we use the public getScrollY/setScrollY and
            // calculate based on the known itemHeight.
            int visibleHeight = list.getHeight();
            int itemHeight = list instanceof ProfileSelectionListWidget ? 18
                    : list instanceof ConditionSelectionListWidget ? 18
                    : list instanceof ProfileManagementListWidget ? 24
                    : 18;
            int entryCount = list.children().size();
            int contentHeight = entryCount * itemHeight + 10; // +10 padding (vanilla)
            int maxScroll = Math.max(0, contentHeight - visibleHeight);
            if (maxScroll <= 0) return;

            int thumbHeight = Math.max(
                    (int)((double)visibleHeight / contentHeight * visibleHeight), 32);
            int trackHeight = visibleHeight - thumbHeight;
            if (trackHeight <= 0) return;

            // Mouse position relative to the track (center the thumb on mouse)
            double relativeY = mouseY - list.getY() - thumbHeight / 2.0;
            relativeY = Math.max(0, Math.min(trackHeight, relativeY));

            double newScroll = (relativeY / trackHeight) * maxScroll;
            list.setScrollY(newScroll);
        }

        // ==================================================================
        //                              DEFAULT TAB
        // ==================================================================
        private void renderDefaultTab() {
            int yPos = 80 + scrollOffset;

            // Profile selector at top of tab
            yPos = renderProfileSelector(yPos);
            yPos += 6;

            NamedLootConfig.Profile profile = getEditingProfile();

            // ==========================================================
            // GENERAL SECTION
            // ==========================================================
            drawSectionHeader(yPos, "options.namedloot.section.general");
            yPos += 20;

            // Global Enable/Disable Toggle
            addCheckbox(
                    "options.namedloot.mod_enabled",
                    profile.enabled,
                    (checkbox) -> profile.enabled = checkbox,
                    this.width / 2 - 100, yPos, 200,
                    "options.namedloot.tooltip.mod_enabled"
            );
            yPos += 24;

            // Vertical Offset Slider
            SliderWidget verticalOffsetSlider = new SliderWidget(this.width / 2 - 100, yPos, 200, 20,
                    Text.translatable("options.namedloot.vertical_offset", profile.verticalOffset),
                    profile.verticalOffset / 2.0F) {
                @Override
                protected void updateMessage() {
                    this.setMessage(Text.translatable("options.namedloot.vertical_offset",
                            String.format("%.2f", profile.verticalOffset)));
                }

                @Override
                protected void applyValue() {
                    profile.verticalOffset = (float) (this.value * 2.0F);
                    this.updateMessage();
                }
            };
            this.addDrawableChild(verticalOffsetSlider);

            this.addDrawableChild(ButtonWidget.builder(
                            Text.translatable("options.namedloot.reset"), button -> {
                                profile.verticalOffset = 0.5F;
                                this.init();
                            }).dimensions(this.width / 2 + 105, yPos, 40, 20)
                    .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.reset_format")))
                    .build());
            yPos += 26;

            // Display Distance Slider
            SliderWidget distanceSlider = new SliderWidget(this.width / 2 - 100, yPos, 200, 20,
                    Text.translatable("options.namedloot.display_distance",
                            profile.displayDistance == 0 ? "∞" :
                                    String.format("%.1f", profile.displayDistance)),
                    profile.displayDistance / 64.0F) {
                @Override
                protected void updateMessage() {
                    this.setMessage(Text.translatable("options.namedloot.display_distance",
                            profile.displayDistance == 0 ? "∞" :
                                    String.format("%.1f", profile.displayDistance)));
                }

                @Override
                protected void applyValue() {
                    profile.displayDistance = (float) (this.value * 64.0F);
                    if (profile.displayDistance < 0.5F) {
                        profile.displayDistance = 0.0F;
                    }
                    this.updateMessage();
                }
            };
            this.addDrawableChild(distanceSlider);

            this.addDrawableChild(ButtonWidget.builder(
                            Text.translatable("options.namedloot.reset"), button -> {
                                profile.displayDistance = 0.0F;
                                this.init();
                            }).dimensions(this.width / 2 + 105, yPos, 40, 20)
                    .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.reset_format")))
                    .build());
            yPos += 30;

            // ==========================================================
            // DISPLAY OPTIONS SECTION
            // ==========================================================
            drawSectionHeader(yPos, "options.namedloot.section.display");
            yPos += 20;

            addCheckbox(
                    "options.namedloot.override_colors",
                    profile.overrideItemColors,
                    (checkbox) -> profile.overrideItemColors = checkbox,
                    this.width / 2 - 100, yPos, 200,
                    null
            );
            yPos += 24;

            addCheckbox(
                    "options.namedloot.show_details",
                    profile.showDetails,
                    (checkbox) -> {
                        profile.showDetails = checkbox;
                        this.init();
                    },
                    this.width / 2 - 100, yPos, 200,
                    null
            );
            yPos += 24;

            if (profile.showDetails) {
                addCheckbox(
                        "options.namedloot.show_details_on_hover",
                        profile.showDetailsOnlyOnHover,
                        (checkbox) -> profile.showDetailsOnlyOnHover = checkbox,
                        this.width / 2 - 80, yPos, 160,
                        null
                );
                yPos += 24;
            }

            addCheckbox(
                    "options.namedloot.show_name_on_hover",
                    profile.showNameOnHover,
                    (checkbox) -> {
                        profile.showNameOnHover = checkbox;
                        this.init();
                    },
                    this.width / 2 - 100, yPos, 200,
                    null
            );
            yPos += 24;

            addCheckbox(
                    "options.namedloot.see_through",
                    profile.useSeeThrough,
                    (checkbox) -> profile.useSeeThrough = checkbox,
                    this.width / 2 - 100, yPos, 200,
                    null
            );
            yPos += 24;

            addCheckbox(
                    "options.namedloot.background_color",
                    profile.useBackgroundColor,
                    (checkbox) -> {
                        profile.useBackgroundColor = checkbox;
                        this.init();
                    },
                    this.width / 2 - 100, yPos, 200,
                    null
            );
            yPos += 24;

            if (profile.useBackgroundColor) {
                int labelSliderBackgroundOpacityY = yPos;
                float opacity = ((profile.backgroundColor >>> 24) & 0xFF) / 255.0F;
                this.addDrawable((context, mouseX, mouseY, delta) -> context.drawTextWithShadow(this.textRenderer,
                        Text.translatable("options.namedloot.item_background_opacity"),
                        this.width / 2 - 100, labelSliderBackgroundOpacityY, 0xFFFFFFFF));
                yPos += 16;

                SliderWidget bgOpacitySlider = new SliderWidget(this.width / 2 - 100, yPos, 200, 20,
                        Text.translatable("options.namedloot.background_opacity_value", (int)(opacity * 100)),
                        opacity) {
                    @Override
                    protected void updateMessage() {
                        this.setMessage(Text.translatable("options.namedloot.background_opacity_value",
                                (int)(this.value * 100)));
                    }

                    @Override
                    protected void applyValue() {
                        int alpha = (int)(this.value * 255) & 0xFF;
                        profile.backgroundColor = (alpha << 24) |
                                (profile.backgroundColor & 0x00FFFFFF);
                        this.updateMessage();
                    }
                };
                this.addDrawableChild(bgOpacitySlider);
                yPos += 26;

                int detailBackgroundTypeYPos = yPos;
                this.addDrawable((context, mouseX, mouseY, delta) -> context.drawTextWithShadow(this.textRenderer,
                        Text.translatable("options.namedloot.detail_background_type"),
                        this.width / 2 - 100, detailBackgroundTypeYPos, 0xFFFFFFFF));
                yPos += 16;

                ButtonWidget boxButton = ButtonWidget.builder(
                        Text.literal("Box"), button -> {
                            profile.useDetailBackgroundBox = true;
                            this.init();
                        }).dimensions(this.width / 2 - 100, yPos, 95, 20).build();

                ButtonWidget inlineButton = ButtonWidget.builder(
                        Text.literal("Inline"), button -> {
                            profile.useDetailBackgroundBox = false;
                            this.init();
                        }).dimensions(this.width / 2 + 5, yPos, 95, 20).build();

                if (profile.useDetailBackgroundBox) {
                    boxButton.active = false;
                } else {
                    inlineButton.active = false;
                }

                this.addDrawableChild(boxButton);
                this.addDrawableChild(inlineButton);
                yPos += 26;

                int labelSliderDetailBackgroundOpacityY = yPos;
                float detailOpacity = ((profile.detailBackgroundColor >>> 24) & 0xFF) / 255.0F;
                this.addDrawable((context, mouseX, mouseY, delta) -> context.drawTextWithShadow(this.textRenderer,
                        Text.translatable("options.namedloot.detail_background_opacity"),
                        this.width / 2 - 100, labelSliderDetailBackgroundOpacityY, 0xFFFFFFFF));
                yPos += 16;

                SliderWidget detailBgOpacitySlider = new SliderWidget(this.width / 2 - 100, yPos, 200, 20,
                        Text.translatable("options.namedloot.background_opacity_value", (int)(detailOpacity * 100)),
                        detailOpacity) {
                    @Override
                    protected void updateMessage() {
                        this.setMessage(Text.translatable("options.namedloot.background_opacity_value",
                                (int)(this.value * 100)));
                    }

                    @Override
                    protected void applyValue() {
                        int alpha = (int)(this.value * 255) & 0xFF;
                        profile.detailBackgroundColor = (alpha << 24) |
                                (profile.detailBackgroundColor & 0x00FFFFFF);
                        this.updateMessage();
                    }
                };
                this.addDrawableChild(detailBgOpacitySlider);
                yPos += 26;
            }

            // ==========================================================
            // TEXT FORMAT SECTION
            // ==========================================================
            yPos += 10;
            drawSectionHeader(yPos, "options.namedloot.section.formatting");
            yPos += 20;

            this.addDrawableChild(ButtonWidget.builder(
                    Text.translatable("options.namedloot.manual_formatting",
                            profile.useManualFormatting ? "ON" : "OFF"), button -> {
                        if (profile.useManualFormatting) {
                            profile.manualTextFormat = profile.textFormat;
                            profile.textFormat = profile.automaticTextFormat;
                        } else {
                            profile.automaticTextFormat = profile.textFormat;
                            profile.textFormat = profile.manualTextFormat;
                        }
                        profile.useManualFormatting = !profile.useManualFormatting;
                        button.setMessage(Text.translatable("options.namedloot.manual_formatting",
                                profile.useManualFormatting ? "ON" : "OFF"));
                        this.init();
                    }).dimensions(this.width / 2 - 100, yPos, 200, 20).build());
            yPos += 26;

            this.textFormatLabelYPos = yPos;
            this.addDrawable((context, mouseX, mouseY, delta) -> context.drawTextWithShadow(this.textRenderer,
                    Text.translatable("options.namedloot.text_format"),
                    this.width / 2 - 100, textFormatLabelYPos, 0xFFFFFFFF));
            yPos += 15;

            this.formatDescriptionYPos = yPos;
            if (profile.useManualFormatting) {
                this.addDrawable((context, mouseX, mouseY, delta) -> context.drawTextWithShadow(this.textRenderer,
                        Text.translatable("options.namedloot.format_description").formatted(Formatting.GRAY),
                        this.width / 2 - 100, formatDescriptionYPos, 0xFFFFFFFF));
            }

            yPos += 36;

            formatField = new TextFieldWidget(this.textRenderer, this.width / 2 - 100, yPos,
                    200, 20, Text.literal(""));
            formatField.setMaxLength(200);
            formatField.setText(profile.textFormat);
            formatField.setChangedListener(text -> profile.textFormat = text);
            this.addDrawableChild(formatField);

            this.addDrawableChild(ButtonWidget.builder(
                            Text.translatable("options.namedloot.reset"), button -> {
                                profile.textFormat = "{name} x{count}";
                                formatField.setText("{name} x{count}");
                            }).dimensions(this.width / 2 + 105, yPos, 40, 20)
                    .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.reset_format")))
                    .build());
            yPos += 30;

            if (profile.useManualFormatting) {
                this.addDrawable((context, mouseX, mouseY, delta) -> {
                    renderColorCodeReference(context);
                });
                yPos += 170;
            } else {
                yPos += 15;

                this.nameColorLabelYPos = yPos;
                this.addDrawable((context, mouseX, mouseY, delta) -> context.drawTextWithShadow(this.textRenderer,
                        Text.translatable("options.namedloot.name_color"),
                        this.width / 2 - 100, nameColorLabelYPos, 0xFFFFFFFF));
                yPos += 16;

                addCheckbox("options.namedloot.name_bold", profile.nameBold,
                        (v) -> profile.nameBold = v, this.width / 2 - 100, yPos, 95, null);
                addCheckbox("options.namedloot.name_italic", profile.nameItalic,
                        (v) -> profile.nameItalic = v, this.width / 2 + 5, yPos, 95, null);
                yPos += 24;
                addCheckbox("options.namedloot.name_underline", profile.nameUnderline,
                        (v) -> profile.nameUnderline = v, this.width / 2 - 100, yPos, 95, null);
                addCheckbox("options.namedloot.name_strikethrough", profile.nameStrikethrough,
                        (v) -> profile.nameStrikethrough = v, this.width / 2 + 5, yPos, 95, null);
                yPos += 26;

                this.addNameColorSlider(yPos, "red", profile.nameRed, profile);
                yPos += 26;
                this.addNameColorSlider(yPos, "green", profile.nameGreen, profile);
                yPos += 26;
                this.addNameColorSlider(yPos, "blue", profile.nameBlue, profile);
                yPos += 26;

                this.addDrawableChild(ButtonWidget.builder(
                                Text.translatable("options.namedloot.reset_colors"), button -> {
                                    profile.nameRed = 1.0F;
                                    profile.nameGreen = 1.0F;
                                    profile.nameBlue = 1.0F;
                                    profile.nameBold = false;
                                    profile.nameItalic = false;
                                    profile.nameUnderline = false;
                                    profile.nameStrikethrough = false;
                                    this.init();
                                }).dimensions(this.width / 2 - 50, yPos, 100, 20)
                        .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.reset_format")))
                        .build());
                yPos += 30;

                this.countColorLabelYPos = yPos;
                this.addDrawable((context, mouseX, mouseY, delta) -> context.drawTextWithShadow(this.textRenderer,
                        Text.translatable("options.namedloot.count_color"),
                        this.width / 2 - 100, countColorLabelYPos, 0xFFFFFFFF));
                yPos += 16;

                addCheckbox("options.namedloot.count_bold", profile.countBold,
                        (v) -> profile.countBold = v, this.width / 2 - 100, yPos, 95, null);
                addCheckbox("options.namedloot.count_italic", profile.countItalic,
                        (v) -> profile.countItalic = v, this.width / 2 + 5, yPos, 95, null);
                yPos += 24;
                addCheckbox("options.namedloot.count_underline", profile.countUnderline,
                        (v) -> profile.countUnderline = v, this.width / 2 - 100, yPos, 95, null);
                addCheckbox("options.namedloot.count_strikethrough", profile.countStrikethrough,
                        (v) -> profile.countStrikethrough = v, this.width / 2 + 5, yPos, 95, null);
                yPos += 26;

                this.addCountColorSlider(yPos, "red", profile.countRed, profile);
                yPos += 26;
                this.addCountColorSlider(yPos, "green", profile.countGreen, profile);
                yPos += 26;
                this.addCountColorSlider(yPos, "blue", profile.countBlue, profile);
                yPos += 26;

                this.addDrawableChild(ButtonWidget.builder(
                                Text.translatable("options.namedloot.reset_colors"), button -> {
                                    profile.countRed = 1.0F;
                                    profile.countGreen = 1.0F;
                                    profile.countBlue = 1.0F;
                                    profile.countBold = false;
                                    profile.countItalic = false;
                                    profile.countUnderline = false;
                                    profile.countStrikethrough = false;
                                    this.init();
                                }).dimensions(this.width / 2 - 50, yPos, 100, 20)
                        .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.reset_format")))
                        .build());
                yPos += 30;
            }

            this.addDrawableChild(ButtonWidget.builder(
                    Text.translatable("options.namedloot.save_and_close"), button -> {
                        NamedLootClient.saveConfig();
                        NamedLootClient.refreshActiveProfile();
                        assert this.client != null;
                        this.client.setScreen(this.parent);
                    }).dimensions(this.width / 2 - 100, yPos, 200, 20).build());
            yPos += 20;

            this.setInitialFocus(formatField);

            int finalYPos = yPos;
            this.contentHeight = finalYPos - (80 + scrollOffset);
        }

        // ==================================================================
        //                             ADVANCED TAB
        // ==================================================================
        private void renderAdvancedTab() {
            int yPos = 80 + scrollOffset;

            // Profile selector at top
            yPos = renderProfileSelector(yPos);
            yPos += 6;

            NamedLootConfig.Profile profile = getEditingProfile();

            drawSectionHeader(yPos, "options.namedloot.section.advanced_rules");
            yPos += 20;

            // Add Rules Button
            this.addDrawableChild(ButtonWidget.builder(
                            Text.translatable("options.namedloot.add_rules"), button -> {
                                profile.advancedRules.add(new NamedLootConfig.AdvancedRule());
                                this.init();
                            }).dimensions(this.width / 2 - 50, yPos, 100, 20)
                    .tooltip(Tooltip.of(Text.translatable("options.namedloot.add_rules")))
                    .build());
            yPos += 30;

            if (profile.advancedRules.isEmpty()) {
                final int noRulesY = yPos;
                this.addDrawable((context, mouseX, mouseY, delta) -> {
                    Text helpText = Text.translatable("options.namedloot.no_rules_help").formatted(Formatting.GRAY, Formatting.ITALIC);
                    context.drawCenteredTextWithShadow(this.textRenderer, helpText,
                            this.width / 2, noRulesY, 0xFFFFFFFF);
                });
                yPos += 40;
            } else {
                int ruleDisplayIndex = 1;
                int configRuleIndex = 0;
                while (configRuleIndex < profile.advancedRules.size()) {
                    final int groupStartIndex = configRuleIndex;
                    NamedLootConfig.AdvancedRule firstRuleInGroup = profile.advancedRules.get(groupStartIndex);

                    final List<NamedLootConfig.AdvancedRule> groupConditions = new ArrayList<>();
                    groupConditions.add(firstRuleInGroup);

                    int nextIndex = groupStartIndex + 1;
                    while (nextIndex < profile.advancedRules.size()) {
                        NamedLootConfig.AdvancedRule nextRule = profile.advancedRules.get(nextIndex);
                        if (nextRule.textFormat != null && !nextRule.textFormat.isEmpty()) {
                            break;
                        }
                        groupConditions.add(nextRule);
                        nextIndex++;
                    }

                    final int headerY = yPos;
                    int finalRuleDisplayIndex = ruleDisplayIndex;
                    this.addDrawable((context, mouseX, mouseY, delta) -> {
                        Text ruleTitle = Text.literal("Rule " + finalRuleDisplayIndex).formatted(Formatting.BOLD);
                        context.drawTextWithShadow(this.textRenderer, ruleTitle,
                                this.width / 2 - 100, headerY, SECTION_TITLE_COLOR);
                    });

                    this.addDrawableChild(ButtonWidget.builder(
                            Text.literal("−").formatted(Formatting.RED), btn -> {
                                profile.advancedRules.removeAll(groupConditions);
                                this.init();
                            }).dimensions(this.width / 2 + 80, yPos, 20, 20).build());
                    yPos += 25;

                    addCheckbox(
                            "options.namedloot.rule_enabled",
                            firstRuleInGroup.ruleEnabled,
                            (checkbox) -> firstRuleInGroup.ruleEnabled = checkbox,
                            this.width / 2 - 100, yPos, 200,
                            "options.namedloot.tooltip.rule_enabled"
                    );
                    yPos += 24;

                    for (int i = 0; i < groupConditions.size(); i++) {
                        final int conditionIndexInConfig = groupStartIndex + i;
                        final NamedLootConfig.AdvancedRule conditionRule = groupConditions.get(i);

                        if (i > 0) {
                            final int andY = yPos;
                            this.addDrawable((context, mouseX, mouseY, delta) ->
                                    context.drawCenteredTextWithShadow(this.textRenderer,
                                            Text.literal("AND").formatted(Formatting.YELLOW, Formatting.BOLD),
                                            this.width / 2, andY, 0xFFFFFFFF));
                            yPos += 15;
                        }

                        // --- Condition label + expand/collapse button ---
                        String currentCond = conditionRule.condition;
                        if (currentCond == null) { currentCond = "Contains"; conditionRule.condition = "Contains"; }

                        // Determine if this condition's list is expanded
                        String condStateKey = "cond_" + groupStartIndex + "_" + i;
                        boolean expanded = expandedConditions.getOrDefault(condStateKey, false);

                        final int conditionLabelY = yPos;
                        this.addDrawable((context, mouseX, mouseY, delta) ->
                                context.drawTextWithShadow(this.textRenderer,
                                        Text.translatable("options.namedloot.condition"),
                                        this.width / 2 - 100, conditionLabelY, 0xFFFFFFFF));

                        // Expand/collapse button — shows current condition + [+] or [-]
                        String toggleLabel = (expanded ? "\u25BC " : "\u25B6 ") + currentCond;
                        this.addDrawableChild(ButtonWidget.builder(
                                Text.literal(toggleLabel), button -> {
                                    expandedConditions.put(condStateKey, !expanded);
                                    this.init();
                                }).dimensions(this.width / 2 - 100, yPos + 14, 200, 20)
                                .tooltip(Tooltip.of(Text.literal("Click to " + (expanded ? "collapse" : "expand") + " condition list")))
                                .build());
                        yPos += 14 + 22; // label + button

                        // --- Condition type list (only when expanded) ---
                        if (expanded) {
                            final int condListTop = yPos;
                            final int condListHeight = 90; // shows 5 rows, scroll for more
                            final int condListWidth = 200;
                            final int condListLeft = this.width / 2 - 100;
                            final String currentCondFinal = currentCond;
                            final NamedLootConfig.AdvancedRule condRuleFinal = conditionRule;

                            ConditionSelectionListWidget condList = new ConditionSelectionListWidget(
                                    this.client, condListWidth, condListHeight, condListTop,
                                    18,
                                    selected -> {
                                        condRuleFinal.condition = selected;
                                        this.init();
                                    });
                            condList.setDimensions(condListWidth, condListHeight);
                        condList.setPosition(condListLeft, condListTop);
                            java.util.List<String> condOptions = new ArrayList<>(java.util.Arrays.asList(CONDITION_TYPES));
                            condList.setOptions(condOptions, currentCondFinal);
                            this.setupList(condList, "condition_" + groupStartIndex + "_" + i);
                            this.addDrawableChild(condList);
                            yPos += condListHeight + 4;
                        }

                        // --- Value field(s) ---
                        // "Has Any Enchantment" needs no value.
                        // "Has Enchantment (with Level)" needs TWO fields (name + level).
                        // All others need one field.
                        boolean isEnchantWithLevel = "Has Enchantment (with Level)".equals(conditionRule.condition);
                        boolean needsNoValue = "Has Any Enchantment".equals(conditionRule.condition);

                        if (isEnchantWithLevel) {
                            // Field 1: Enchantment name (optional)
                            final int value1LabelY = yPos;
                            this.addDrawable((context, mouseX, mouseY, delta) ->
                                    context.drawTextWithShadow(this.textRenderer,
                                            Text.literal("Enchantment (optional):"),
                                            this.width / 2 - 100, value1LabelY, 0xFFFFFFFF));
                            yPos += 16;

                            TextFieldWidget enchField = new TextFieldWidget(this.textRenderer,
                                    this.width / 2 - 100, yPos, 180, 20, Text.literal(""));
                            enchField.setText(conditionRule.value);
                            enchField.setPlaceholder(Text.literal("e.g. Sharpness or minecraft:sharpness").formatted(Formatting.DARK_GRAY));
                            enchField.setChangedListener(text -> conditionRule.value = text);
                            this.addDrawableChild(enchField);

                            // Remove condition button
                            this.addDrawableChild(ButtonWidget.builder(
                                            Text.literal("\u2212").formatted(Formatting.RED), button -> {
                                                profile.advancedRules.remove(conditionIndexInConfig);
                                                if (conditionIndexInConfig == groupStartIndex && groupConditions.size() > 1) {
                                                    profile.advancedRules.get(groupStartIndex).textFormat = firstRuleInGroup.textFormat;
                                                }
                                                this.init();
                                            }).dimensions(this.width / 2 + 85, yPos, 20, 20)
                                    .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.remove_condition")))
                                    .build());
                            yPos += 26;

                            // Field 2: Min level (optional)
                            final int value2LabelY = yPos;
                            this.addDrawable((context, mouseX, mouseY, delta) ->
                                    context.drawTextWithShadow(this.textRenderer,
                                            Text.literal("Min Level (optional):"),
                                            this.width / 2 - 100, value2LabelY, 0xFFFFFFFF));
                            yPos += 16;

                            TextFieldWidget levelField = new TextFieldWidget(this.textRenderer,
                                    this.width / 2 - 100, yPos, 180, 20, Text.literal(""));
                            levelField.setText(conditionRule.value2);
                            levelField.setPlaceholder(Text.literal("e.g. 5 (leave empty = any level)").formatted(Formatting.DARK_GRAY));
                            levelField.setChangedListener(text -> conditionRule.value2 = text);
                            this.addDrawableChild(levelField);
                            yPos += 26;

                        } else if (!needsNoValue) {
                            // Single value field with dynamic label
                            String dynLabel = "Value (" + conditionRule.condition + "):";
                            final int valueLabelY = yPos;
                            this.addDrawable((context, mouseX, mouseY, delta) ->
                                    context.drawTextWithShadow(this.textRenderer,
                                            Text.literal(dynLabel),
                                            this.width / 2 - 100, valueLabelY, 0xFFFFFFFF));
                            yPos += 16;

                            TextFieldWidget valueField = new TextFieldWidget(this.textRenderer,
                                    this.width / 2 - 100, yPos, 180, 20, Text.literal(""));
                            valueField.setText(conditionRule.value);
                            valueField.setChangedListener(text -> conditionRule.value = text);
                            this.addDrawableChild(valueField);

                            this.addDrawableChild(ButtonWidget.builder(
                                            Text.literal("\u2212").formatted(Formatting.RED), button -> {
                                                profile.advancedRules.remove(conditionIndexInConfig);
                                                if (conditionIndexInConfig == groupStartIndex && groupConditions.size() > 1) {
                                                    profile.advancedRules.get(groupStartIndex).textFormat = firstRuleInGroup.textFormat;
                                                }
                                                this.init();
                                            }).dimensions(this.width / 2 + 85, yPos, 20, 20)
                                    .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.remove_condition")))
                                    .build());
                            yPos += 26;
                        } else {
                            // "Has Any Enchantment" — no value needed
                            final int hintY = yPos;
                            this.addDrawable((context, mouseX, mouseY, delta) ->
                                    context.drawTextWithShadow(this.textRenderer,
                                            Text.literal("(no value needed)").formatted(Formatting.DARK_GRAY),
                                            this.width / 2 - 100, hintY, 0xFFFFFFFF));
                            // Remove button for chained conditions
                            if (i > 0) {
                                this.addDrawableChild(ButtonWidget.builder(
                                                Text.literal("\u2212").formatted(Formatting.RED), button -> {
                                                    profile.advancedRules.remove(conditionIndexInConfig);
                                                    this.init();
                                                }).dimensions(this.width / 2 + 85, yPos, 20, 20)
                                        .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.remove_condition")))
                                        .build());
                            }
                            yPos += 26;
                        }
                    }

                    // Add Condition button
                    this.addDrawableChild(ButtonWidget.builder(
                                    Text.translatable("options.namedloot.add_condition").formatted(Formatting.GREEN), button -> {
                                        int insertAtIndex = groupStartIndex + groupConditions.size();
                                        NamedLootConfig.AdvancedRule newCondition = new NamedLootConfig.AdvancedRule();
                                        newCondition.textFormat = "";
                                        profile.advancedRules.add(insertAtIndex, newCondition);
                                        this.init();
                                    }).dimensions(this.width / 2 - 100, yPos, 205, 20)
                            .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.add_condition")))
                            .build());
                    yPos += 26;

                    // Shared format field
                    final int formatLabelY = yPos;
                    this.addDrawable((context, mouseX, mouseY, delta) ->
                            context.drawTextWithShadow(this.textRenderer,
                                    Text.translatable("options.namedloot.rule_format"),
                                    this.width / 2 - 100, formatLabelY, 0xFFFFFFFF));
                    yPos += 16;

                    TextFieldWidget advFormatField = new TextFieldWidget(this.textRenderer,
                            this.width / 2 - 100, yPos, 200, 20, Text.literal(""));
                    advFormatField.setMaxLength(200);
                    advFormatField.setText(firstRuleInGroup.textFormat);
                    final NamedLootConfig.Profile profileRef = profile;
                    final int groupStartFinal = groupStartIndex;
                    advFormatField.setChangedListener(text ->
                            profileRef.advancedRules.get(groupStartFinal).textFormat = text);
                    this.addDrawableChild(advFormatField);

                    this.addDrawableChild(ButtonWidget.builder(
                                    Text.translatable("options.namedloot.reset"), button -> {
                                        profile.advancedRules.get(groupStartIndex).textFormat = "{name} x{count}";
                                        this.init();
                                    }).dimensions(this.width / 2 + 105, yPos, 40, 20)
                            .tooltip(Tooltip.of(Text.translatable("options.namedloot.tooltip.reset_format")))
                            .build());
                    yPos += 26;

                    if (configRuleIndex + groupConditions.size() < profile.advancedRules.size()) {
                        final int separatorY = yPos;
                        this.addDrawable((context, mouseX, mouseY, delta) -> context.fill(this.width / 2 - 80, separatorY,
                                this.width / 2 + 80, separatorY + 1, 0x33FFFFFF));
                        yPos += 10;
                    }
                    yPos += 10;

                    configRuleIndex += groupConditions.size();
                    ruleDisplayIndex++;
                }
            }

            this.addDrawableChild(ButtonWidget.builder(
                    Text.translatable("options.namedloot.save_and_close"), button -> {
                        NamedLootClient.saveConfig();
                        NamedLootClient.refreshActiveProfile();
                        assert this.client != null;
                        this.client.setScreen(this.parent);
                    }).dimensions(this.width / 2 - 100, yPos, 200, 20).build());
            yPos += 20;

            int minSpacing = 20;
            int referenceWidth = 230;
            int mainContentWidth = 410;

            int availableLeftSpace = (this.width / 2 - mainContentWidth / 2) - minSpacing;
            boolean canFitLeft = availableLeftSpace >= referenceWidth;

            needsInlineColorReference = !(canFitLeft);

            int extraTopPadding = 12;
            int finalYPos = yPos;
            int computedContentHeight;
            if (needsInlineColorReference) {
                int inlineY = yPos + extraTopPadding;
                this.addDrawable((context, mouseX, mouseY, delta) ->
                        renderColorCodeContentAt(context, this.width / 2 - 100, this.width / 2 + 20, inlineY, false));
                computedContentHeight = finalYPos - (80 + scrollOffset) + 190;
            } else {
                computedContentHeight = finalYPos - (80 + scrollOffset);
            }

            this.contentHeight = computedContentHeight;
        }

        // ==================================================================
        //                             PROFILES TAB
        // ==================================================================
        private void renderProfilesTab() {
            int yPos = 80 + scrollOffset;

            // ==========================================================
            // PROFILE MANAGEMENT SECTION
            // ==========================================================
            drawSectionHeader(yPos, "options.namedloot.section.profiles");
            yPos += 20;

            // "Add Profile" + name field
            final int addLabelY = yPos;
            this.addDrawable((context, mouseX, mouseY, delta) ->
                    context.drawTextWithShadow(this.textRenderer,
                            Text.translatable("options.namedloot.new_profile_name"),
                            this.width / 2 - 100, addLabelY, 0xFFFFFFFF));
            yPos += 16;

            profileNameField = new TextFieldWidget(this.textRenderer,
                    this.width / 2 - 100, yPos, 145, 20, Text.literal(""));
            profileNameField.setMaxLength(32);
            profileNameField.setPlaceholder(Text.literal("My Profile").formatted(Formatting.GRAY));
            this.addDrawableChild(profileNameField);

            this.addDrawableChild(ButtonWidget.builder(
                    Text.translatable("options.namedloot.add_profile"), button -> {
                        String name = profileNameField.getText().trim();
                        if (name.isEmpty()) return;
                        String key = uniqueProfileKey(name);
                        NamedLootConfig.Profile p = new NamedLootConfig.Profile();
                        p.displayName = name;
                        NamedLootClient.CONFIG.profiles.put(key, p);
                        profileNameField.setText("");
                        NamedLootClient.saveConfig();
                        this.init();
                    }).dimensions(this.width / 2 + 50, yPos, 95, 20).build());
            yPos += 30;

            // Current world info (shown above the merged list so the user knows
            // which world the [Bind]/[Unbind] buttons will affect).
            if (NamedLootClient.currentWorldKey != null) {
                final int curY = yPos;
                this.addDrawable((context, mouseX, mouseY, delta) -> {
                    context.drawTextWithShadow(this.textRenderer,
                            Text.translatable("options.namedloot.current_world"),
                            this.width / 2 - 140, curY, 0xFFFFFFFF);
                    context.drawTextWithShadow(this.textRenderer,
                            Text.literal(NamedLootClient.currentWorldLabel).formatted(Formatting.AQUA),
                            this.width / 2 - 140, curY + 12, 0xFFFFFFFF);
                });
                yPos += 30;
            } else {
                final int hintY = yPos;
                this.addDrawable((context, mouseX, mouseY, delta) ->
                        context.drawTextWithShadow(this.textRenderer,
                                Text.translatable("options.namedloot.not_in_world_hint").formatted(Formatting.GRAY, Formatting.ITALIC),
                                this.width / 2 - 140, hintY, 0xFFFFFFFF));
                yPos += 26;
            }

            // ==========================================================
            // MERGED PROFILE LIST — single list that handles everything:
            //  - Profile name (click to set as default)
            //  - Status icons: ★ default, ▶ active, 🔗 bound to current world
            //  - Inline buttons: [Bind/Unbind] (if in world) [Rename] [Copy] [Delete]
            // This replaces the previous 3 separate lists (management, default
            // selector, binding selector) so the UI doesn't blow up vertically
            // when many profiles exist.
            // ==========================================================
            final int listLabelY = yPos;
            this.addDrawable((context, mouseX, mouseY, delta) ->
                    context.drawTextWithShadow(this.textRenderer,
                            Text.translatable("options.namedloot.profiles_list").formatted(Formatting.UNDERLINE),
                            this.width / 2 - 140, listLabelY, 0xFFFFFFFF));
            yPos += 18;

            {
                java.util.List<ProfileManagementListWidget.Option> mgmtOptions = new ArrayList<>();
                String currentBoundProfile = NamedLootClient.currentWorldKey != null
                        ? NamedLootClient.CONFIG.bindings.get(NamedLootClient.currentWorldKey)
                        : null;
                for (String key : new ArrayList<>(NamedLootClient.CONFIG.profiles.keySet())) {
                    NamedLootConfig.Profile p = NamedLootClient.CONFIG.profiles.get(key);
                    ProfileManagementListWidget.Option o = new ProfileManagementListWidget.Option(key, p.displayName);
                    o.isActive = (NamedLootClient.activeProfile == p);
                    o.isDefault = key.equals(NamedLootClient.CONFIG.defaultProfileName);
                    o.isBuiltIn = key.equals(NamedLootConfig.DEFAULT_PROFILE_KEY);
                    o.isBoundToCurrentWorld = key.equals(currentBoundProfile);
                    mgmtOptions.add(o);
                }

                // Minimum height for 5 rows (even if fewer profiles exist),
                // capped at 8 rows (scroll for the rest).
                int mgmtVisibleRows = Math.max(5, Math.min(mgmtOptions.size(), 8));
                int mgmtListHeight = mgmtVisibleRows * 24;
                int mgmtListWidth = 280; // reduced from 320 to minimize empty space
                int mgmtListLeft = this.width / 2 - mgmtListWidth / 2;

                ProfileManagementListWidget mgmtList = new ProfileManagementListWidget(
                        this.client, mgmtListWidth, mgmtListHeight, yPos, 24,
                        NamedLootClient.currentWorldKey != null,
                        // onRenameRequested — refresh UI (renamingKey already set by widget)
                        key -> this.init(),
                        // onCopyRequested
                        key -> {
                            NamedLootConfig.Profile src = NamedLootClient.CONFIG.profiles.get(key);
                            if (src == null) return;
                            String baseName = src.displayName + " Copy";
                            String newKey = uniqueProfileKey(baseName);
                            NamedLootConfig.Profile copy = new NamedLootConfig.Profile(src);
                            copy.displayName = baseName;
                            NamedLootClient.CONFIG.profiles.put(newKey, copy);
                            NamedLootClient.saveConfig();
                            this.init();
                        },
                        // onDeleteRequested
                        key -> {
                            NamedLootClient.CONFIG.profiles.remove(key);
                            NamedLootClient.CONFIG.bindings.values().removeIf(v -> v.equals(key));
                            if (NamedLootClient.CONFIG.defaultProfileName.equals(key)) {
                                NamedLootClient.CONFIG.defaultProfileName = NamedLootConfig.DEFAULT_PROFILE_KEY;
                            }
                            if (editingProfileKey != null && editingProfileKey.equals(key)) {
                                editingProfileKey = NamedLootConfig.DEFAULT_PROFILE_KEY;
                            }
                            NamedLootClient.saveConfig();
                            NamedLootClient.refreshActiveProfile();
                            this.init();
                        },
                        // onSetDefault — click on profile name
                        key -> {
                            NamedLootClient.CONFIG.defaultProfileName = key;
                            NamedLootClient.saveConfig();
                            NamedLootClient.refreshActiveProfile();
                            this.init();
                        },
                        // onToggleBinding — Bind/Unbind button
                        key -> {
                            if (NamedLootClient.currentWorldKey == null) return;
                            String current = NamedLootClient.CONFIG.bindings.get(NamedLootClient.currentWorldKey);
                            if (key.equals(current)) {
                                NamedLootClient.CONFIG.bindings.remove(NamedLootClient.currentWorldKey);
                            } else {
                                NamedLootClient.CONFIG.bindings.put(NamedLootClient.currentWorldKey, key);
                            }
                            NamedLootClient.saveConfig();
                            NamedLootClient.refreshActiveProfile();
                            this.init();
                        },
                        // onRenameConfirmed
                        (oldKey, newDisplayName) -> {
                            NamedLootConfig.Profile p = NamedLootClient.CONFIG.profiles.get(oldKey);
                            if (p == null) return false;
                            String newKey = uniqueProfileKey(newDisplayName);
                            if (newKey.equals(oldKey)) {
                                p.displayName = newDisplayName;
                            } else {
                                java.util.LinkedHashMap<String, NamedLootConfig.Profile> rebuilt = new java.util.LinkedHashMap<>();
                                for (Map.Entry<String, NamedLootConfig.Profile> e : NamedLootClient.CONFIG.profiles.entrySet()) {
                                    if (e.getKey().equals(oldKey)) {
                                        p.displayName = newDisplayName;
                                        rebuilt.put(newKey, p);
                                    } else {
                                        rebuilt.put(e.getKey(), e.getValue());
                                    }
                                }
                                NamedLootClient.CONFIG.profiles = rebuilt;
                                Map<String, String> newBindings = new java.util.HashMap<>();
                                for (Map.Entry<String, String> b : NamedLootClient.CONFIG.bindings.entrySet()) {
                                    newBindings.put(b.getKey(), b.getValue().equals(oldKey) ? newKey : b.getValue());
                                }
                                NamedLootClient.CONFIG.bindings = newBindings;
                                if (NamedLootClient.CONFIG.defaultProfileName.equals(oldKey)) {
                                    NamedLootClient.CONFIG.defaultProfileName = newKey;
                                }
                                if (editingProfileKey != null && editingProfileKey.equals(oldKey)) {
                                    editingProfileKey = newKey;
                                }
                            }
                            renamingKey = null;
                            NamedLootClient.saveConfig();
                            NamedLootClient.refreshActiveProfile();
                            this.init();
                            return true;
                        });
                this.setupList(mgmtList, "profiles_management");
                mgmtList.setDimensions(mgmtListWidth, mgmtListHeight);
                mgmtList.setPosition(mgmtListLeft, yPos);
                mgmtList.setOptions(mgmtOptions);
                this.addDrawableChild(mgmtList);
                yPos += mgmtListHeight + 8;
            }

            // ==========================================================
            // ALL OTHER BINDINGS (not the current world)
            // Shows world→profile mappings for worlds other than the current
            // one, with a delete button each. The current world's binding is
            // managed via the [Bind]/[Unbind] buttons in the list above.
            // ==========================================================
            if (!NamedLootClient.CONFIG.bindings.isEmpty()) {
                drawSectionHeader(yPos, "options.namedloot.section.all_bindings");
                yPos += 20;

                for (String worldKey : new ArrayList<>(NamedLootClient.CONFIG.bindings.keySet())) {
                    // Skip current world — it's managed in the list above
                    if (worldKey.equals(NamedLootClient.currentWorldKey)) continue;
                    String profileName = NamedLootClient.CONFIG.bindings.get(worldKey);
                    NamedLootConfig.Profile p = NamedLootClient.CONFIG.profiles.get(profileName);
                    String display = p != null ? p.displayName : "(missing)";
                    final int rowY = yPos;

                    this.addDrawable((context, mouseX, mouseY, delta) -> {
                        context.drawTextWithShadow(this.textRenderer,
                                Text.literal(worldKey).formatted(Formatting.AQUA),
                                this.width / 2 - 100, rowY, 0xFFFFFFFF);
                        context.drawTextWithShadow(this.textRenderer,
                                Text.literal("\u2192 " + display).formatted(Formatting.GOLD),
                                this.width / 2 - 100, rowY + 12, 0xFFFFFFFF);
                    });

                    this.addDrawableChild(ButtonWidget.builder(
                            Text.literal("\u2715").formatted(Formatting.RED), button -> {
                                NamedLootClient.CONFIG.bindings.remove(worldKey);
                                NamedLootClient.saveConfig();
                                NamedLootClient.refreshActiveProfile();
                                this.init();
                            }).dimensions(this.width / 2 + 85, yPos, 20, 20).build());
                    yPos += 30;
                }
            }

            // Save and close button
            this.addDrawableChild(ButtonWidget.builder(
                    Text.translatable("options.namedloot.save_and_close"), button -> {
                        NamedLootClient.saveConfig();
                        NamedLootClient.refreshActiveProfile();
                        assert this.client != null;
                        this.client.setScreen(this.parent);
                    }).dimensions(this.width / 2 - 100, yPos, 200, 20).build());
            yPos += 20;

            int finalYPos = yPos;
            this.contentHeight = finalYPos - (80 + scrollOffset);
        }

        // ==================================================================
        //                           SHARED UI HELPERS
        // ==================================================================

        /** Renders the profile selector at the top of Default/Advanced tabs. */
        private int renderProfileSelector(int yPos) {
            final int labelY = yPos;
            this.addDrawable((context, mouseX, mouseY, delta) ->
                    context.drawTextWithShadow(this.textRenderer,
                            Text.translatable("options.namedloot.editing_profile"),
                            this.width / 2 - 100, labelY, 0xFFFFFFFF));
            yPos += 16;

            String currentKey = resolveEditingKey();

            // Build the list of options (one per profile)
            java.util.List<ProfileSelectionListWidget.Option> options = new ArrayList<>();
            for (String key : new ArrayList<>(NamedLootClient.CONFIG.profiles.keySet())) {
                NamedLootConfig.Profile p = NamedLootClient.CONFIG.profiles.get(key);
                ProfileSelectionListWidget.Option o = new ProfileSelectionListWidget.Option(key, p.displayName);
                o.isActive = (NamedLootClient.activeProfile == p);
                o.isDefault = key.equals(NamedLootClient.CONFIG.defaultProfileName);
                o.isSelected = key.equals(currentKey);
                options.add(o);
            }

            // List height: cap at 5 rows visible, but expand if fewer profiles
            int visibleRows = Math.min(Math.max(options.size(), 1), 5);
            int listHeight = visibleRows * 18;
            int listWidth = 200;
            int listLeft = this.width / 2 - 100;

            ProfileSelectionListWidget list = new ProfileSelectionListWidget(
                    this.client, listWidth, listHeight, yPos,
                    18,
                    selectedKey -> {
                        editingProfileKey = selectedKey;
                        this.init();
                    });
            list.setDimensions(listWidth, listHeight);
            list.setPosition(listLeft, yPos);
            list.setOptions(options);
            this.setupList(list, "editing_profile");
            this.addDrawableChild(list);

            yPos += listHeight + 6;
            return yPos;
        }

        /** Build a unique profile key from a display name. */
        private String uniqueProfileKey(String displayName) {
            String base = displayName == null ? "profile" : displayName.trim();
            if (base.isEmpty()) base = "profile";
            String key = base;
            int n = 2;
            while (NamedLootClient.CONFIG.profiles.containsKey(key)) {
                key = base + " (" + n + ")";
                n++;
            }
            return key;
        }

        // Helper method to draw a section header with a separator line
        private void drawSectionHeader(int yPos, String translationKey) {
            final int y = yPos;
            this.addDrawable((context, mouseX, mouseY, delta) -> {
                Text sectionTitle = Text.translatable(translationKey).formatted(Formatting.BOLD);
                context.drawTextWithShadow(this.textRenderer, sectionTitle,
                        this.width / 2 - 100, y, SECTION_TITLE_COLOR);

                context.fill(this.width / 2 - 100, y + 12,
                        this.width / 2 + 100, y + 13, SECTION_SEPARATOR_COLOR);
            });
        }

        // Helper method for adding checkboxes with consistent styling
        private void addCheckbox(String translationKey, boolean configValue, Consumer<Boolean> configSetter,
                                 int x, int y, int width, @Nullable String tooltipKey) {
            MutableText label = Text.empty()
                    .append(Text.literal(configValue ? "☑ " : "☐ ").formatted(Formatting.GREEN))
                    .append(Text.translatable(translationKey));

            ButtonWidget checkbox = ButtonWidget.builder(label, button -> {
                        boolean newState = !configValue;
                        configSetter.accept(newState);
                        this.init(); // refresh
                    }).dimensions(x, y, width, 20)
                    .tooltip(tooltipKey != null ? Tooltip.of(Text.translatable(tooltipKey)) : null)
                    .build();

            this.addDrawableChild(checkbox);
        }

        private void addNameColorSlider(int y, String type, float initialValue, NamedLootConfig.Profile profile) {
            SliderWidget slider = new SliderWidget(this.width / 2 - 100, y, 200, 20,
                    Text.translatable("options.namedloot.name_" + type, (int)(initialValue * 255)),
                    initialValue) {
                @Override
                protected void updateMessage() {
                    this.setMessage(Text.translatable("options.namedloot.name_" + type, (int)(this.value * 255)));
                }

                @Override
                protected void applyValue() {
                    switch (type) {
                        case "red" -> profile.nameRed = (float) this.value;
                        case "green" -> profile.nameGreen = (float) this.value;
                        case "blue" -> profile.nameBlue = (float) this.value;
                    }
                    this.updateMessage();
                }
            };
            this.addDrawableChild(slider);
        }

        private void addCountColorSlider(int y, String type, float initialValue, NamedLootConfig.Profile profile) {
            SliderWidget slider = new SliderWidget(this.width / 2 - 100, y, 200, 20,
                    Text.translatable("options.namedloot.count_" + type, (int)(initialValue * 255)),
                    initialValue) {
                @Override
                protected void updateMessage() {
                    this.setMessage(Text.translatable("options.namedloot.count_" + type, (int)(this.value * 255)));
                }

                @Override
                protected void applyValue() {
                    switch (type) {
                        case "red" -> profile.countRed = (float) this.value;
                        case "green" -> profile.countGreen = (float) this.value;
                        case "blue" -> profile.countBlue = (float) this.value;
                    }
                    this.updateMessage();
                }
            };
            this.addDrawableChild(slider);
        }

        private void validateScrollOffset() {
            final int contentYStart = 80;
            final int bottomMargin = 25;
            int visibleHeight = this.height - contentYStart - bottomMargin;

            if (scrollOffset > 0) {
                scrollOffset = 0;
            }

            if (contentHeight <= visibleHeight) {
                scrollOffset = 0;
            } else if (scrollOffset < -(contentHeight - visibleHeight)) {
                scrollOffset = -(contentHeight - visibleHeight);
            }
        }

        @Override
        public void resize(net.minecraft.client.MinecraftClient client, int width, int height) {
            super.resize(client, width, height);
        }

        @Override
        public boolean keyPressed(net.minecraft.client.input.KeyInput keyInput) {
            int keyCode = keyInput.key();
            // Dispatch Up/Down arrow keys ONLY to the list widget the user last
            // interacted with (looked up by listId, which survives init() rebuilds).
            // We MUST return true here and NOT fall through to super.keyPressed
            // for arrow keys, because vanilla's ParentElement.keyPressed would
            // dispatch to whatever element currently has focus — which may be a
            // different list widget than the one the user intended.
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_UP
                    || keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN) {
                var target = findLastInteractedList();
                if (target != null) {
                    if (target.keyPressed(keyInput)) {
                        return true;
                    }
                }
                // If no last-interacted list, swallow arrow keys to prevent
                // vanilla from dispatching them to an arbitrary focused list.
                return true;
            }
            return super.keyPressed(keyInput);
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            // Let list widgets handle their own scrolling when the mouse is over them
            for (var child : this.children()) {
                if (child instanceof net.minecraft.client.gui.widget.EntryListWidget
                        && child.isMouseOver(mouseX, mouseY)) {
                    return child.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
                }
            }
            // Otherwise, scroll the main content area
            scrollOffset = scrollOffset + (int)(verticalAmount * 20);
            validateScrollOffset();
            this.init();
            return true;
        }

        @Override
        public boolean mouseDragged(net.minecraft.client.gui.Click click, double deltaX, double deltaY) {
            double mouseX = click.x();
            double mouseY = click.y();
            int button = click.button();
            // Handle MANUAL list-widget scrollbar drag first.
            if (button == 0 && draggedListScrollbar != null) {
                // The list widget might have been rebuilt by init() — find the
                // current one by listId. If not found (e.g. tab changed), cancel.
                String id = getListId(draggedListScrollbar);
                var current = findListById(id);
                if (current == null) {
                    draggedListScrollbar = null;
                    return false;
                }
                manualScrollList(current, mouseY);
                return true;
            }
            if (isScrolling) {
                scrollOffset = scrollOffset - (int)deltaY;
                validateScrollOffset();
                this.init();
                return true;
            }
            return super.mouseDragged(click, deltaX, deltaY);
        }

        /** Find a list widget by listId among current children. */
        private net.minecraft.client.gui.widget.EntryListWidget<?> findListById(String id) {
            if (id == null) return null;
            for (var child : this.children()) {
                if (child instanceof ProfileSelectionListWidget pslw && id.equals(pslw.getListId())) return pslw;
                if (child instanceof ConditionSelectionListWidget cslw && id.equals(cslw.getListId())) return cslw;
                if (child instanceof ProfileManagementListWidget pmlw && id.equals(pmlw.getListId())) return pmlw;
            }
            return null;
        }

        /** Helper to get listId from any of our list widget types. */
        private static String getListId(net.minecraft.client.gui.widget.EntryListWidget<?> list) {
            if (list instanceof ProfileSelectionListWidget p) return p.getListId();
            if (list instanceof ConditionSelectionListWidget c) return c.getListId();
            if (list instanceof ProfileManagementListWidget m) return m.getListId();
            return null;
        }

        @Override
        public boolean mouseClicked(net.minecraft.client.gui.Click click, boolean quickAction) {
            double mouseX = click.x();
            double mouseY = click.y();
            int button = click.button();
            // Handle tab button clicks (3 tabs now)
            if (mouseY >= 35 && mouseY <= 55) {
                int w = 64; // width per tab
                int gap = 4;
                int totalW = w * 3 + gap * 2;
                int startX = this.width / 2 - totalW / 2;
                if (mouseX >= startX && mouseX <= startX + totalW) {
                    int newTab;
                    if (mouseX < startX + w) {
                        newTab = 0;
                    } else if (mouseX < startX + w * 2 + gap) {
                        newTab = 1;
                    } else {
                        newTab = 2;
                    }
                    if (newTab != currentTab) {
                        currentTab = newTab;
                        scrollOffset = 0; // reset main content scroll on tab change
                        lastInteractedListId = null; // reset which list gets arrow keys
                        draggedListScrollbar = null; // cancel any scrollbar drag
                    }
                    this.init();
                    return true;
                }
            }

 
            if (button == 0) {
                for (var child : this.children()) {
                    if (child instanceof net.minecraft.client.gui.widget.EntryListWidget<?> list) {
                        if (isOnListScrollbar(list, mouseX, mouseY) && list.children().size() > 0) {
                            // Only allow drag if the list actually overflows
                            // (has more entries than fit). Otherwise the scrollbar
                            // isn't drawn and dragging is meaningless.
                            int visibleHeight = list.getHeight();
                            int itemHeight = list instanceof ProfileManagementListWidget ? 24 : 18;
                            int contentHeight = list.children().size() * itemHeight + 10;
                            if (contentHeight > visibleHeight) {
                                draggedListScrollbar = list;
                                scrollbarDragStartMouseY = mouseY;
                                scrollbarDragStartScrollY = list.getScrollY();
                                // Immediately scroll to where the user clicked
                                manualScrollList(list, mouseY);
                                return true;
                            }
                        }
                    }
                }
            }

            // Detect clicks on the MAIN screen scrollbar (rightmost 12px).
            if (button == 0 && mouseX > this.width - 15) {
                boolean overListWidget = false;
                for (var child : this.children()) {
                    if (child instanceof net.minecraft.client.gui.widget.EntryListWidget
                            && child.isMouseOver(mouseX, mouseY)) {
                        overListWidget = true;
                        break;
                    }
                }
                if (!overListWidget) {
                    isScrolling = true;
                    return true;
                }
            }

            if (mouseY >= 80) {
                return super.mouseClicked(click, quickAction);
            }

            return false;
        }

        @Override
        public boolean mouseReleased(net.minecraft.client.gui.Click click) {
            int button = click.button();
            if (button == 0) {
                isScrolling = false;
                draggedListScrollbar = null;
            }
            return super.mouseReleased(click);
        }

        /** Flag to prevent double renderBackground call (explicit + super.render). */
        private boolean backgroundRendered = false;

        @Override
        public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
            if (!backgroundRendered) {
                super.renderBackground(context, mouseX, mouseY, delta);
                backgroundRendered = true;
            }
        }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            //this.renderBackground(context, mouseX, mouseY, delta);

            Text titleText = Text.literal("✦ ").formatted(Formatting.GOLD)
                    .append(this.title)
                    .append(Text.literal(" ✦").formatted(Formatting.GOLD));
            int titleX = this.width / 2;
            int titleY = 15;

            context.drawCenteredTextWithShadow(this.textRenderer, titleText, titleX, titleY, 0xFFFFFFFF);

            renderTabButtons(context, mouseX, mouseY, delta);

            int clipStartY = 80;
            int clipHeight = this.height - clipStartY - 25;

            context.enableScissor(0, clipStartY, this.width, clipStartY + clipHeight);

            super.render(context, mouseX, mouseY, delta);

            renderColorPreviews(context);

            renderColorCodeReference(context);

            context.disableScissor();

            // Render list-widget tooltips OUTSIDE the scissor area so they
            // aren't clipped. Each list widget captures the hovered entry's
            // tooltip during its render pass and stores it for us to draw now.
            for (var child : this.children()) {
                if (child instanceof ProfileSelectionListWidget pslw) {
                    pslw.renderPendingTooltip(context);
                } else if (child instanceof ConditionSelectionListWidget cslw) {
                    cslw.renderPendingTooltip(context);
                } else if (child instanceof ProfileManagementListWidget pmlw) {
                    pmlw.renderPendingTooltip(context);
                }
            }

            if (contentHeight > clipHeight) {
                drawScrollbar(context);
            }

            // Reset flag for next frame
            backgroundRendered = false;
        }

        private void renderTabButtons(DrawContext context, int mouseX, int mouseY, float delta) {
            int w = 64;
            int gap = 4;
            int totalW = w * 3 + gap * 2;
            int startX = this.width / 2 - totalW / 2;

            ButtonWidget defaultButton = ButtonWidget.builder(
                    Text.literal("Default"), button -> {
                        if (currentTab != 0) { currentTab = 0; scrollOffset = 0; lastInteractedListId = null; }
                        this.init();
                    })
                    .dimensions(startX, 35, w, 20).build();
            ButtonWidget advancedButton = ButtonWidget.builder(
                    Text.literal("Advanced"), button -> {
                        if (currentTab != 1) { currentTab = 1; scrollOffset = 0; lastInteractedListId = null; }
                        this.init();
                    })
                    .dimensions(startX + w + gap, 35, w, 20).build();
            ButtonWidget profilesButton = ButtonWidget.builder(
                    Text.literal("Profiles"), button -> {
                        if (currentTab != 2) { currentTab = 2; scrollOffset = 0; lastInteractedListId = null; }
                        this.init();
                    })
                    .dimensions(startX + (w + gap) * 2, 35, w, 20).build();

            if (currentTab == 0) defaultButton.active = false;
            else if (currentTab == 1) advancedButton.active = false;
            else profilesButton.active = false;

            defaultButton.render(context, mouseX, mouseY, delta);
            advancedButton.render(context, mouseX, mouseY, delta);
            profilesButton.render(context, mouseX, mouseY, delta);
        }

        private void drawScrollbar(DrawContext context) {
            int visibleHeight = this.height - 80 - 25;
            float contentRatio = (float)visibleHeight / Math.max(contentHeight, 1);
            int scrollbarHeight = Math.max((int)(visibleHeight * contentRatio), 32);

            float scrollRatio = 0;
            if (contentHeight > visibleHeight) {
                scrollRatio = (float)Math.abs(scrollOffset) / Math.max(1, contentHeight - visibleHeight);
            }

            int scrollbarY = 80 + (int)((visibleHeight - scrollbarHeight) * scrollRatio);
            int scrollbarX = this.width - 10;

            context.fillGradient(
                    scrollbarX, 80,
                    scrollbarX + 4, this.height - 25,
                    0x40000000, 0x40202020
            );

            context.fillGradient(
                    scrollbarX, scrollbarY,
                    scrollbarX + 4, scrollbarY + scrollbarHeight,
                    0x80BBBBBB, 0x80999999
            );

            context.fill(scrollbarX, scrollbarY, scrollbarX + 4, scrollbarY + 1, 0x40FFFFFF);
                context.fill(scrollbarX, scrollbarY + scrollbarHeight - 1, scrollbarX + 4, scrollbarY + scrollbarHeight, 0x40FFFFFF);
                context.fill(scrollbarX, scrollbarY, scrollbarX + 1, scrollbarY + scrollbarHeight, 0x40FFFFFF);
                context.fill(scrollbarX + 3, scrollbarY, scrollbarX + 4, scrollbarY + scrollbarHeight, 0x40FFFFFF);
        }

        private void renderColorPreviews(DrawContext context) {
            if (currentTab != 0) return;
            NamedLootConfig.Profile profile = getEditingProfile();
            if (profile == null) return;

            if (!profile.useManualFormatting) {
                int namePreviewY = nameColorLabelYPos + 88;
                int nameRed = (int)(profile.nameRed * 255);
                int nameGreen = (int)(profile.nameGreen * 255);
                int nameBlue = (int)(profile.nameBlue * 255);
                int nameColor = (nameRed << 16) | (nameGreen << 8) | nameBlue | 0xFF000000;

                if (namePreviewY + PREVIEW_SIZE > 25 && namePreviewY < this.height - 25) {
                    drawEnhancedColorPreview(context, this.width / 2 + PREVIEW_X_OFFSET, namePreviewY, nameColor);
                }

                int countPreviewY = countColorLabelYPos + 88;
                int countRed = (int)(profile.countRed * 255);
                int countGreen = (int)(profile.countGreen * 255);
                int countBlue = (int)(profile.countBlue * 255);
                int countColor = (countRed << 16) | (countGreen << 8) | countBlue | 0xFF000000;

                if (countPreviewY + PREVIEW_SIZE > 25 && countPreviewY < this.height - 25) {
                    drawEnhancedColorPreview(context, this.width / 2 + PREVIEW_X_OFFSET, countPreviewY, countColor);
                }
            }

            // Format preview
            int formatPreviewY = this.formatField != null ? this.formatField.getY() - 20 : 0;
            if (formatPreviewY > 25 && formatPreviewY < this.height - 25) {
                MutableText previewText = createPreviewText(profile);

                int boxWidth = 200;
                int boxHeight = 20;
                int boxX = this.width / 2 - boxWidth / 2;
                int boxY = formatPreviewY - 5;

                context.fillGradient(boxX, boxY, boxX + boxWidth, boxY + boxHeight, 0x40202040, 0x40404080);
                context.fill(boxX, boxY, boxX + boxWidth, boxY + 1, 0x55AAAAAA);
                    context.fill(boxX, boxY + boxHeight - 1, boxX + boxWidth, boxY + boxHeight, 0x55AAAAAA);
                    context.fill(boxX, boxY, boxX + 1, boxY + boxHeight, 0x55AAAAAA);
                    context.fill(boxX + boxWidth - 1, boxY, boxX + boxWidth, boxY + boxHeight, 0x55AAAAAA);

                context.drawCenteredTextWithShadow(this.textRenderer, previewText, this.width / 2, formatPreviewY, 0xFFFFFFFF);
            }
        }

        private void renderColorCodeReference(DrawContext context) {
            if (currentTab == 0 && getEditingProfile() != null && getEditingProfile().useManualFormatting) {
                int fieldY = this.formatField != null ? this.formatField.getY() : 0;
                renderColorCodeContentAt(context, this.width / 2 - 100, this.width / 2 + 20,
                        fieldY + 26, false);
            } else if (currentTab == 1) {
                int referenceBoxHeight = 320;
                int minSpacing = 20;
                int referenceWidth = 230;
                int mainContentWidth = 410;
                int referenceX = this.width / 2 - mainContentWidth / 2 - referenceWidth - minSpacing;
                int referenceY = 120;
                if (!needsInlineColorReference) {
                    context.fillGradient(
                            referenceX - 10, referenceY - 10,
                            referenceX + referenceWidth + 10, referenceY + referenceBoxHeight + 10,
                            0x80000000, 0x80202020
                    );
                    int rbX = referenceX - 10, rbY = referenceY - 10, rbW = referenceWidth + 20, rbH = referenceBoxHeight + 20;
                    context.fill(rbX, rbY, rbX + rbW, rbY + 1, 0x88FFFFFF);
                    context.fill(rbX, rbY + rbH - 1, rbX + rbW, rbY + rbH, 0x88FFFFFF);
                    context.fill(rbX, rbY, rbX + 1, rbY + rbH, 0x88FFFFFF);
                    context.fill(rbX + rbW - 1, rbY, rbX + rbW, rbY + rbH, 0x88FFFFFF);

                    renderColorCodeContentAt(context, referenceX, referenceX + 110, referenceY, true);
                }
            }
        }

        private void renderColorCodeContentAt(DrawContext context, int leftX, int rightX, int startY, boolean withTitle) {
            int colorY = startY;

            if (withTitle) {
                context.drawTextWithShadow(this.textRenderer,
                        Text.translatable("options.namedloot.format_codes").formatted(Formatting.UNDERLINE),
                        leftX, colorY, 0xFFFFFFFF);
                colorY += 20;
            } else {
                context.drawTextWithShadow(this.textRenderer,
                        Text.translatable("options.namedloot.format_codes").formatted(Formatting.UNDERLINE),
                        leftX, colorY, 0xFFFFFFFF);
                colorY += 16;
            }

            context.drawTextWithShadow(this.textRenderer, Text.literal("&0 ").append(
                    Text.literal("Black").formatted(Formatting.BLACK)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&8 ").append(
                    Text.literal("Dark Gray").formatted(Formatting.DARK_GRAY)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&1 ").append(
                    Text.literal("Dark Blue").formatted(Formatting.DARK_BLUE)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&9 ").append(
                    Text.literal("Blue").formatted(Formatting.BLUE)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&2 ").append(
                    Text.literal("Dark Green").formatted(Formatting.DARK_GREEN)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&a ").append(
                    Text.literal("Green").formatted(Formatting.GREEN)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&3 ").append(
                    Text.literal("Dark Aqua").formatted(Formatting.DARK_AQUA)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&b ").append(
                    Text.literal("Aqua").formatted(Formatting.AQUA)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&4 ").append(
                    Text.literal("Dark Red").formatted(Formatting.DARK_RED)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&c ").append(
                    Text.literal("Red").formatted(Formatting.RED)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&5 ").append(
                    Text.literal("Dark Purple").formatted(Formatting.DARK_PURPLE)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&d ").append(
                    Text.literal("Light Purple").formatted(Formatting.LIGHT_PURPLE)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&6 ").append(
                    Text.literal("Gold").formatted(Formatting.GOLD)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&e ").append(
                    Text.literal("Yellow").formatted(Formatting.YELLOW)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&7 ").append(
                    Text.literal("Gray").formatted(Formatting.GRAY)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&f ").append(
                    Text.literal("White").formatted(Formatting.WHITE)), rightX, colorY, 0xFFFFFFFF);
            colorY += 18;

            context.drawTextWithShadow(this.textRenderer,
                    Text.literal("Formatting Codes:").formatted(Formatting.UNDERLINE),
                    leftX, colorY, 0xFFFFFFFF);
            colorY += 16;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&l ").append(
                    Text.literal("Bold").formatted(Formatting.BOLD)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&n ").append(
                    Text.literal("Underline").formatted(Formatting.UNDERLINE)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&o ").append(
                    Text.literal("Italic").formatted(Formatting.ITALIC)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&m ").append(
                    Text.literal("Strikethrough").formatted(Formatting.STRIKETHROUGH)), rightX, colorY, 0xFFFFFFFF);
            colorY += 12;

            context.drawTextWithShadow(this.textRenderer, Text.literal("&k ").append(
                    Text.literal("Obfuscated").formatted(Formatting.OBFUSCATED)), leftX, colorY, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, Text.literal("&r ").append(
                    Text.literal("Reset")), rightX, colorY, 0xFFFFFFFF);
        }

        private void drawEnhancedColorPreview(DrawContext context, int x, int y, int color) {
            int previewWidth = PREVIEW_SIZE;
            int previewHeight = PREVIEW_SIZE;

            context.fillGradient(x - 2, y - 2, x + previewWidth + 2, y + previewHeight + 2, 0xFF222222, 0xFF444444);
            context.fill(x - 1, y - 1, x + previewWidth + 1, y + previewHeight + 1, 0xFFAAAAAA);
            context.fill(x, y, x + previewWidth, y + previewHeight, color);
        }

        private MutableText createPreviewText(NamedLootConfig.Profile profile) {
            ItemStack previewItem = new ItemStack(net.minecraft.item.Items.DIAMOND);
            previewItem.setCount(64);

            if (profile.useManualFormatting) {
                return WorldRenderEventHandler.parseFormattedText(
                        profile.textFormat, previewItem, String.valueOf(previewItem.getCount()), profile);
            } else {
                return WorldRenderEventHandler.createAutomaticFormattedText(
                        previewItem, String.valueOf(previewItem.getCount()), profile);
            }
        }
    }
}
