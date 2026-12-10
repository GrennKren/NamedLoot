package com.namedloot;

import com.namedloot.config.NamedLootConfig;
import net.fabricmc.fabric.api.client.rendering.v1.SubmitRenderPhases;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.feature.TextFeatureRenderer;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.FluidTags;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import com.mojang.math.Axis;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;

public class WorldRenderEventHandler {
    /**
     * Submits must be made in COLLECT_SUBMITS: FeatureRenderDispatcher#prepareFrame drains the submit storage
     * before the main pass, so submits made in later events are only drawn on the next frame.
     *
     * The label background goes into the "afterTerrain" phase, which is executed after translucent terrain (water).
     * The vanilla "texts" phase runs before water; its depth-writing label background would make the water
     * behind the label disappear. The glyphs stay in "texts" so labels of submerged items remain visible.
     * Use -Dnamedloot.submitPhase=texts to fall back to the plain vanilla submit.
     */
    private static final boolean USE_AFTER_TERRAIN_PHASE = !"texts".equals(System.getProperty("namedloot.submitPhase", "after_terrain"));

    /**
     * Classic transparency (26.2) draws "texts" BEFORE water. Water drawn later is tinted over / replaces anything
     * behind the label, so a label that is ABOVE the water surface must be drawn entirely AFTER water
     * (glyphs + background, depth-tested against it), like labels outside water. A label that is really INSIDE
     * water keeps the split (glyphs before water so they stay visible, tinted).
     *
     * -Dnamedloot.labelMode=auto  (default) decide per label as above
     * -Dnamedloot.labelMode=after always draw the whole label after water
     * -Dnamedloot.labelMode=split always use the split (previous behaviour)
     */
    private static final String LABEL_MODE = System.getProperty("namedloot.labelMode", "auto");

    /** Whether the label currently being submitted sits inside water (set per item in renderItemNameTag). */
    private static boolean labelInWater = false;

    private static boolean isLabelInWater(Minecraft client, double x, double y, double z) {
        if (client.level == null) return false;
        BlockPos pos = BlockPos.containing(x, y, z);
        var fluid = client.level.getFluidState(pos);
        if (!fluid.is(FluidTags.WATER)) return false;
        // inside the water column only if below the actual water surface of this block
        return y < pos.getY() + fluid.getHeight(client.level, pos);
    }

    public static void registerEvents() {
        LevelRenderEvents.COLLECT_SUBMITS.register(WorldRenderEventHandler::submitNameTags);
    }

    private static void submitText(LevelRenderContext context, com.mojang.blaze3d.vertex.PoseStack matrices, float x, float y,
                                   FormattedCharSequence text, boolean dropShadow, Font.DisplayMode mode,
                                   int light, int color, int backgroundColor, int outlineColor) {
        if (!USE_AFTER_TERRAIN_PHASE) {
            context.submitNodeCollector().submitText(matrices, x, y, text, dropShadow, mode, light, color, backgroundColor, outlineColor);
            return;
        }
        boolean whole = "after".equals(LABEL_MODE) || ("auto".equals(LABEL_MODE) && !labelInWater);
        // See-through labels have no depth test, so drawing them after water keeps them crisp instead of tinted by the water.
        boolean seeThroughAfterWater = mode == Font.DisplayMode.SEE_THROUGH && !"split".equals(LABEL_MODE);
        if ((mode == Font.DisplayMode.NORMAL && whole) || seeThroughAfterWater) {
            // Label above water (or see-through): glyphs and background both after water.
            context.submitNodeCollector().submitCustom(SubmitRenderPhases.AFTER_TERRAIN,
                    new TextFeatureRenderer.Submit(new Matrix4f(matrices.last().pose()), x, y, text, dropShadow, mode,
                            light, color, backgroundColor, outlineColor));
            return;
        }
        if (mode == Font.DisplayMode.NORMAL && (backgroundColor >>> 24) != 0) {
            // Background only (almost invisible glyphs), drawn AFTER water so the water behind the label is not cut out.
            context.submitNodeCollector().submitCustom(SubmitRenderPhases.AFTER_TERRAIN,
                    new TextFeatureRenderer.Submit(new Matrix4f(matrices.last().pose()), x, y, text, false, mode,
                            light, 0x01FFFFFF, backgroundColor, 0));
            backgroundColor = 0;
            // The glyphs stay in the vanilla "texts" phase (before water) so labels of submerged items remain visible.
            context.submitNodeCollector().submitText(matrices, x, y, text, dropShadow, mode, light, color, 0, outlineColor);
            return;
        }
        context.submitNodeCollector().submitText(matrices, x, y, text, dropShadow, mode, light, color, backgroundColor, outlineColor);
    }

    private static void submitNameTags(LevelRenderContext context) {
        {
            Minecraft client = Minecraft.getInstance();
            if (client.isPaused() || client.level == null) return;
            NamedLootConfig.Profile cfg = NamedLootClient.activeProfile;
            if (cfg == null) { cfg = NamedLootClient.CONFIG.getDefaultProfile(); NamedLootClient.activeProfile = cfg; }
            final NamedLootConfig.Profile config = cfg;
            List<ItemEntity> itemEntitiesToRender = new ArrayList<>();
            for (ItemEntity entity : client.level.getEntitiesOfClass(ItemEntity.class,
                    new AABB(client.gameRenderer.mainCamera().blockPosition()).inflate(
                            config.displayDistance > 0 ? config.displayDistance : 64), itemEntity -> true)) {
                if (config.displayDistance > 0) {
                    double distance = client.gameRenderer.mainCamera().position().distanceTo(entity.position());
                    if (distance > config.displayDistance) continue;
                }
                if (config.showNameOnHover) {
                    if (isPlayerLookingAt(client, entity, config)) itemEntitiesToRender.add(entity);
                } else { itemEntitiesToRender.add(entity); }
            }
            if (itemEntitiesToRender.isEmpty()) return;
            com.mojang.blaze3d.vertex.PoseStack matrices = context.poseStack();
            float tickDelta = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            Font textRenderer = client.font;
            Vec3 cameraPos = client.gameRenderer.mainCamera().position();
            itemEntitiesToRender.sort(Comparator.comparingDouble(entity -> -entity.position().distanceTo(cameraPos)));
            for (ItemEntity entity : itemEntitiesToRender) {
                renderItemNameTag(entity, matrices, context, client, textRenderer, tickDelta, config);
            }
        }
    }

    private static boolean isPlayerLookingAt(Minecraft client, ItemEntity entity, NamedLootConfig.Profile config) {
        Vec3 entityPos = entity.position();
        AABB entityBox = entity.getBoundingBox();
        assert client.player != null;
        Vec3 lookVec = client.player.getLookAngle();
        Vec3 playerPos = client.player.getEyePosition();
        double reachDistance = config.displayDistance > 0 ? config.displayDistance : 32.0;
        Vec3 endPos = playerPos.add(lookVec.scale(reachDistance));
        var hitResult = entityBox.inflate(0.5).clip(playerPos, endPos);
        if (hitResult.isEmpty()) return false;
        assert client.level != null;
        var blockHitResult = client.level.clip(new ClipContext(playerPos, entityPos,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, client.player));
        if (blockHitResult.getType() != HitResult.Type.MISS) {
            double blockDist = blockHitResult.getLocation().distanceTo(playerPos);
            double entityDist = entityPos.distanceTo(playerPos);
            return !(blockDist < entityDist);
        }
        return true;
    }

    private static void renderItemNameTag(ItemEntity entity, com.mojang.blaze3d.vertex.PoseStack matrices,
                                          LevelRenderContext context, Minecraft client, Font textRenderer,
                                          float tickDelta, NamedLootConfig.Profile config) {
        if (matrices == null) return;
        MutableComponent formattedText = null;
        ItemStack stack = entity.getItem();
        String name = stack.getHoverName().getString();
        int count = stack.getCount();
        List<NamedLootConfig.AdvancedRule> rules = config.advancedRules;
        boolean advancedRuleApplied = false;
        int i = 0;
        while (i < rules.size()) {
            NamedLootConfig.AdvancedRule leader = rules.get(i);
            if (!leader.ruleEnabled) {
                int nextGroupStartIndex = i + 1;
                while (nextGroupStartIndex < rules.size() && (rules.get(nextGroupStartIndex).textFormat == null || rules.get(nextGroupStartIndex).textFormat.isEmpty())) nextGroupStartIndex++;
                i = nextGroupStartIndex; continue;
            }
            List<NamedLootConfig.AdvancedRule> groupConditions = new ArrayList<>();
            groupConditions.add(leader);
            int nextIndex = i + 1;
            while (nextIndex < rules.size() && (rules.get(nextIndex).textFormat == null || rules.get(nextIndex).textFormat.isEmpty())) {
                groupConditions.add(rules.get(nextIndex)); nextIndex++;
            }
            boolean allConditionsMet = true;
            for (NamedLootConfig.AdvancedRule condition : groupConditions) {
                if (!checkCondition(condition, stack, name, count)) { allConditionsMet = false; break; }
            }
            if (allConditionsMet) {
                formattedText = parseFormattedText(leader.textFormat, stack, String.valueOf(count), config);
                advancedRuleApplied = true; break;
            }
            i = nextIndex;
        }
        if (!advancedRuleApplied) {
            if (!config.enabled) return;
            if (config.useManualFormatting) {
                formattedText = parseFormattedText(config.textFormat, stack, String.valueOf(count), config);
            } else {
                formattedText = createAutomaticFormattedText(stack, String.valueOf(count), config);
            }
        }
        matrices.pushPose();
        Vec3 interpolatedPos = entity.getPosition(tickDelta);
        labelInWater = isLabelInWater(client, interpolatedPos.x,
                interpolatedPos.y + entity.getBbHeight() + config.verticalOffset, interpolatedPos.z);
        Vec3 cameraPos = client.gameRenderer.mainCamera().position();
        matrices.translate(interpolatedPos.x - cameraPos.x, interpolatedPos.y - cameraPos.y + entity.getBbHeight() + config.verticalOffset, interpolatedPos.z - cameraPos.z);
        float cameraYaw = client.gameRenderer.mainCamera().yRot();
        float cameraPitch = client.gameRenderer.mainCamera().xRot();
        matrices.mulPose(Axis.YP.rotationDegrees(-cameraYaw));
        matrices.mulPose(Axis.XP.rotationDegrees(cameraPitch));
        matrices.scale(-0.025F, -0.025F, -0.025F);
        float textOffset = -textRenderer.width(formattedText) / 2.0F;
        boolean shouldShowDetails = false;
        if (advancedRuleApplied) shouldShowDetails = config.showDetails;
        else if (config.enabled) shouldShowDetails = config.showDetails;
        if (shouldShowDetails && config.showDetailsOnlyOnHover) shouldShowDetails = isPlayerLookingAt(client, entity, config);
        List<Component> details = new ArrayList<>();
        if (shouldShowDetails) {
            ItemEnchantments enchantments = getAllEnchantments(entity.getItem());
            for (Holder<Enchantment> enchantmentEntry : enchantments.keySet()) {
                int level = enchantments.getLevel(enchantmentEntry);
                details.add(Enchantment.getFullname(enchantmentEntry, level));
            }
        }
        Font.DisplayMode layerType = config.useSeeThrough ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.NORMAL;
        int backgroundColor = config.useBackgroundColor ? config.backgroundColor : 0x00000000;
        float mainTextY = shouldShowDetails && !details.isEmpty() ? -(details.size() * 10) - 10 : 0;
        submitText(context, matrices, textOffset, mainTextY, formattedText.getVisualOrderText(), false, layerType, 0xF000F0, 0xFFFFFFFF, backgroundColor, 0);
        if (shouldShowDetails && !details.isEmpty() && config.useBackgroundColor && config.useDetailBackgroundBox) {
            int maxWidth = details.stream().mapToInt(textRenderer::width).max().orElse(0);
            int spaceWidth = textRenderer.width(" ");
            int numSpaces = (maxWidth + 8) / Math.max(spaceWidth, 1);
            StringBuilder spaces = new StringBuilder();
            for (int s = 0; s < numSpaces; s++) spaces.append(" ");
            var spaceSeq = Component.literal(spaces.toString()).getVisualOrderText();
            float yOffset = 0;
            for (int d = 0; d < details.size(); d++) {
                submitText(context, matrices, textOffset - 2, -(details.size() * 10) + 2 + yOffset, spaceSeq, false, layerType, 0xF000F0, 0x00000000, config.detailBackgroundColor, 0);
                yOffset += 10;
            }
        }
        if (shouldShowDetails && !details.isEmpty()) {
            float yOffset = 0;
            int detailColor = 0xFFAAAAAA;
            int detailBgColor = (config.useBackgroundColor && !config.useDetailBackgroundBox) ? config.detailBackgroundColor : 0x00000000;
            for (Component detail : details) {
                submitText(context, matrices, textOffset, -(details.size() * 10) + 2 + yOffset, detail.getVisualOrderText(), false, layerType, 0xF000F0, detailColor, detailBgColor, 0);
                yOffset += 10;
            }
        }
        matrices.popPose();
    }


    private static ItemEnchantments getAllEnchantments(ItemStack stack) {
        ItemEnchantments ench = stack.getEnchantments();
        if (ench.isEmpty()) {
            ench = stack.getOrDefault(net.minecraft.core.component.DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        }
        return ench;
    }

    private static boolean checkCondition(NamedLootConfig.AdvancedRule rule, ItemStack stack, String name, int count) {
        if (rule.value == null) rule.value = "";
        if (rule.value2 == null) rule.value2 = "";
        if (rule.condition == null) rule.condition = "Contains";
        switch (rule.condition) {
            case "Contains": if (rule.value.isEmpty()) return false; return name.toLowerCase().contains(rule.value.toLowerCase());
            case "Count <": try { return count < Integer.parseInt(rule.value); } catch (NumberFormatException e) { return false; }
            case "Count >": try { return count > Integer.parseInt(rule.value); } catch (NumberFormatException e) { return false; }
            case "Count =": try { return count == Integer.parseInt(rule.value); } catch (NumberFormatException e) { return false; }
            case "Has Enchantment (with Level)": {
                String needle = rule.value.toLowerCase().trim();
                int minLevel = -1;
                if (!rule.value2.trim().isEmpty()) { try { minLevel = Integer.parseInt(rule.value2.trim()); } catch (NumberFormatException e) { minLevel = -1; } }
                ItemEnchantments enchants = getAllEnchantments(stack);
                for (Holder<Enchantment> entry : enchants.keySet()) {
                    boolean nameMatch = needle.isEmpty();
                    if (!nameMatch) {
                        String id = entry.unwrapKey().map(k -> k.identifier().toString()).orElse("");
                        if (id.toLowerCase().contains(needle)) nameMatch = true;
                        if (!nameMatch) { String display = Enchantment.getFullname(entry, enchants.getLevel(entry)).getString(); if (display.toLowerCase().contains(needle)) nameMatch = true; }
                    }
                    if (!nameMatch) continue;
                    if (minLevel < 0 || enchants.getLevel(entry) >= minLevel) return true;
                }
                return false;
            }
            case "Has Enchantment": {
                if (rule.value.isEmpty()) return false;
                String needle = rule.value.toLowerCase();
                ItemEnchantments enchants = getAllEnchantments(stack);
                for (Holder<Enchantment> entry : enchants.keySet()) {
                    String id = entry.unwrapKey().map(k -> k.identifier().toString()).orElse("");
                    if (id.toLowerCase().contains(needle)) return true;
                    String display = Enchantment.getFullname(entry, enchants.getLevel(entry)).getString();
                    if (display.toLowerCase().contains(needle)) return true;
                }
                return false;
            }
            case "Enchant Level >=": {
                int level; try { level = Integer.parseInt(rule.value); } catch (NumberFormatException e) { return false; }
                ItemEnchantments enchants = getAllEnchantments(stack);
                for (Holder<Enchantment> entry : enchants.keySet()) { if (enchants.getLevel(entry) >= level) return true; }
                return false;
            }
            case "Has Any Enchantment": return !getAllEnchantments(stack).isEmpty();
            case "Rarity Is": { if (rule.value.isEmpty()) return false; try { Rarity r = Rarity.valueOf(rule.value.toUpperCase()); return stack.getRarity() == r; } catch (IllegalArgumentException e) { return false; } }
            case "Item ID Is": { if (rule.value.isEmpty()) return false; return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equalsIgnoreCase(rule.value); }
            case "Item ID Contains": { if (rule.value.isEmpty()) return false; return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().toLowerCase().contains(rule.value.toLowerCase()); }
        }
        return false;
    }

    public static MutableComponent createAutomaticFormattedText(ItemStack itemStack, String countText, NamedLootConfig.Profile config) {
        MutableComponent formattedText = Component.literal("");
        String format = config.textFormat;
        int configNameColor = ((int)(config.nameRed * 255) << 16) | ((int)(config.nameGreen * 255) << 8) | (int)(config.nameBlue * 255);
        int countColor = ((int)(config.countRed * 255) << 16) | ((int)(config.countGreen * 255) << 8) | (int)(config.countBlue * 255);
        int currentIndex = 0;
        while (currentIndex < format.length()) {
            int nameIndex = format.indexOf("{name}", currentIndex);
            int countIndex = format.indexOf("{count}", currentIndex);
            int nextPlaceholderIndex = -1; String placeholderType = null;
            if (nameIndex != -1 && (countIndex == -1 || nameIndex < countIndex)) { nextPlaceholderIndex = nameIndex; placeholderType = "name"; }
            else if (countIndex != -1) { nextPlaceholderIndex = countIndex; placeholderType = "count"; }
            if (nextPlaceholderIndex == -1) { formattedText.append(Component.literal(format.substring(currentIndex))); break; }
            if (nextPlaceholderIndex > currentIndex) formattedText.append(Component.literal(format.substring(currentIndex, nextPlaceholderIndex)));
            if ("name".equals(placeholderType)) {
                if (!config.overrideItemColors) {
                    TextColor existingColor = itemStack.getHoverName().getStyle().getColor();
                    boolean isCommon = itemStack.getRarity().equals(Rarity.COMMON);
                    if (existingColor != null && existingColor != TextColor.fromLegacyFormat(ChatFormatting.WHITE) || !isCommon) {
                        formattedText.append(itemStack.getStyledHoverName().copy());
                    } else {
                        Style nameStyle = Style.EMPTY.withColor(configNameColor);
                        if (config.nameBold) nameStyle = nameStyle.withBold(true);
                        if (config.nameItalic) nameStyle = nameStyle.withItalic(true);
                        if (config.nameUnderline) nameStyle = nameStyle.withUnderlined(true);
                        if (config.nameStrikethrough) nameStyle = nameStyle.withStrikethrough(true);
                        formattedText.append(Component.literal(itemStack.getHoverName().getString()).setStyle(nameStyle));
                    }
                } else {
                    Style nameStyle = Style.EMPTY.withColor(configNameColor);
                    if (config.nameBold) nameStyle = nameStyle.withBold(true);
                    if (config.nameItalic) nameStyle = nameStyle.withItalic(true);
                    if (config.nameUnderline) nameStyle = nameStyle.withUnderlined(true);
                    if (config.nameStrikethrough) nameStyle = nameStyle.withStrikethrough(true);
                    formattedText.append(Component.literal(itemStack.getHoverName().getString()).setStyle(nameStyle));
                }
                currentIndex = nextPlaceholderIndex + "{name}".length();
            } else {
                Style countStyle = Style.EMPTY.withColor(countColor);
                if (config.countBold) countStyle = countStyle.withBold(true);
                if (config.countItalic) countStyle = countStyle.withItalic(true);
                if (config.countUnderline) countStyle = countStyle.withUnderlined(true);
                if (config.countStrikethrough) countStyle = countStyle.withStrikethrough(true);
                formattedText.append(Component.literal(countText).setStyle(countStyle));
                currentIndex = nextPlaceholderIndex + "{count}".length();
            }
        }
        return formattedText;
    }

    public static MutableComponent parseFormattedText(String format, ItemStack itemStack, String countText, NamedLootConfig.Profile config) {
        MutableComponent result = Component.literal("");
        Style currentStyle = Style.EMPTY;
        StringBuilder currentSegment = new StringBuilder();
        for (int i = 0; i < format.length(); i++) {
            char c = format.charAt(i);
            if (c == '&' && i + 1 < format.length()) {
                if (!currentSegment.isEmpty()) { result.append(Component.literal(currentSegment.toString()).setStyle(currentStyle)); currentSegment.setLength(0); }
                currentStyle = applyFormatCode(currentStyle, format.charAt(++i)); continue;
            }
            if (c == '{') {
                int placeholderEnd = format.indexOf('}', i);
                if (placeholderEnd != -1) {
                    String placeholder = format.substring(i, placeholderEnd + 1);
                    if (placeholder.equals("{name}")) {
                        result.append(Component.literal(currentSegment.toString()).setStyle(currentStyle)); currentSegment.setLength(0);
                        MutableComponent nameText;
                        if (!config.overrideItemColors && (itemStack.getHoverName().getStyle().getColor() != null || !itemStack.getRarity().equals(Rarity.COMMON))) {
                            nameText = itemStack.getStyledHoverName().copy();
                        } else { nameText = Component.literal(itemStack.getHoverName().getString()).setStyle(currentStyle); }
                        result.append(nameText); i = placeholderEnd; continue;
                    } else if (placeholder.equals("{count}")) {
                        result.append(Component.literal(currentSegment.toString()).setStyle(currentStyle)); currentSegment.setLength(0);
                        result.append(Component.literal(countText).setStyle(currentStyle)); i = placeholderEnd; continue;
                    }
                }
            }
            currentSegment.append(c);
        }
        if (!currentSegment.isEmpty()) result.append(Component.literal(currentSegment.toString()).setStyle(currentStyle));
        return result;
    }

    private static Style applyFormatCode(Style currentStyle, char code) {
        return switch (code) {
            case '0' -> currentStyle.withColor(TextColor.fromRgb(0x000000));
            case '1' -> currentStyle.withColor(TextColor.fromRgb(0x0000AA));
            case '2' -> currentStyle.withColor(TextColor.fromRgb(0x00AA00));
            case '3' -> currentStyle.withColor(TextColor.fromRgb(0x00AAAA));
            case '4' -> currentStyle.withColor(TextColor.fromRgb(0xAA0000));
            case '5' -> currentStyle.withColor(TextColor.fromRgb(0xAA00AA));
            case '6' -> currentStyle.withColor(TextColor.fromRgb(0xFFAA00));
            case '7' -> currentStyle.withColor(TextColor.fromRgb(0xAAAAAA));
            case '8' -> currentStyle.withColor(TextColor.fromRgb(0x555555));
            case '9' -> currentStyle.withColor(TextColor.fromRgb(0x5555FF));
            case 'a' -> currentStyle.withColor(TextColor.fromRgb(0x55FF55));
            case 'b' -> currentStyle.withColor(TextColor.fromRgb(0x55FFFF));
            case 'c' -> currentStyle.withColor(TextColor.fromRgb(0xFF5555));
            case 'd' -> currentStyle.withColor(TextColor.fromRgb(0xFF55FF));
            case 'e' -> currentStyle.withColor(TextColor.fromRgb(0xFFFF55));
            case 'f' -> currentStyle.withColor(TextColor.fromRgb(0xFFFFFF));
            case 'k' -> currentStyle.withObfuscated(true);
            case 'l' -> currentStyle.withBold(true);
            case 'm' -> currentStyle.withStrikethrough(true);
            case 'n' -> currentStyle.withUnderlined(true);
            case 'o' -> currentStyle.withItalic(true);
            case 'r' -> Style.EMPTY;
            default -> currentStyle;
        };
    }
}
