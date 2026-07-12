package com.namedloot;

import com.namedloot.config.NamedLootConfig;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.text.MutableText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.util.Formatting;
import net.minecraft.util.Rarity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Box;
import net.minecraft.enchantment.EnchantmentHelper;

import java.util.*;

import net.minecraft.world.RaycastContext;
import org.joml.Matrix4f;

public class WorldRenderEventHandler {

    public static void registerEvents() {
        // Register the event that fires after entities are rendered
        WorldRenderEvents.END_MAIN.register((context) -> {
            MinecraftClient client = MinecraftClient.getInstance();

            // Skip if game is paused or no world is loaded
            if (client.isPaused() || client.world == null) {
                return;
            }

            // Defensive: make sure we always have an active profile.
            NamedLootConfig.Profile cfg = NamedLootClient.activeProfile;
            if (cfg == null) {
                cfg = NamedLootClient.CONFIG.getDefaultProfile();
                NamedLootClient.activeProfile = cfg;
            }
            final NamedLootConfig.Profile config = cfg;

            // Get all item entities within range
            List<ItemEntity> itemEntitiesToRender = new ArrayList<>();

            // Loop through all entities directly for compatibility
            for (ItemEntity entity : client.world.getEntitiesByClass(ItemEntity.class,
                    // Use a box around the camera to find item entities
                    new Box(client.gameRenderer.getCamera().getBlockPos()).expand(
                            // Use max distance from config, or default to 64 blocks
                            config.displayDistance > 0 ?
                                    config.displayDistance : 64),
                    // Simple predicate that accepts all item entities
                    itemEntity -> true)) {

                // Apply distance check if needed
                if (config.displayDistance > 0) {
                    double distance = client.gameRenderer.getCamera().getCameraPos().distanceTo(new Vec3d(entity.getX(), entity.getY(), entity.getZ()));
                    if (distance > config.displayDistance) {
                        continue;
                    }
                }

                // If showNameOnHover is enabled, check if the player is looking at this entity
                if (config.showNameOnHover) {
                    if (isPlayerLookingAt(client, entity, config)) {
                        itemEntitiesToRender.add(entity);
                    }
                } else {
                    // Normal behavior - add all items
                    itemEntitiesToRender.add(entity);
                }
            }

            // Skip if no entities to render
            if (itemEntitiesToRender.isEmpty()) {
                return;
            }

            // Get render state
            MatrixStack matrices = context.matrices();
            float tickDelta = client.getRenderTickCounter().getTickProgress(false);

            TextRenderer textRenderer = client.textRenderer;
            VertexConsumerProvider.Immediate immediate = client.getBufferBuilders().getEntityVertexConsumers();

            Vec3d cameraPos = client.gameRenderer.getCamera().getCameraPos();

            // Fix z position
            itemEntitiesToRender.sort(Comparator.comparingDouble(
                    entity -> -new Vec3d(entity.getX(), entity.getY(), entity.getZ()).distanceTo(cameraPos)
            ));

            // Render all item name tags
            for (ItemEntity entity : itemEntitiesToRender) {
                renderItemNameTag(entity, matrices, immediate, client, textRenderer, tickDelta, config);
            }
        });
    }

    private static boolean isPlayerLookingAt(MinecraftClient client, ItemEntity entity, NamedLootConfig.Profile config) {
        // Get the entity's position and bounding box
        Vec3d entityPos = new Vec3d(entity.getX(), entity.getY(), entity.getZ());
        Box entityBox = entity.getBoundingBox();

        // Get player's look vector
        assert client.player != null;
        Vec3d lookVec = client.player.getRotationVec(1.0F);
        Vec3d playerPos = client.player.getEyePos();

        // Determine the reach distance for hover detection
        double reachDistance;

        if (config.displayDistance > 0) {
            // If displayDistance is set, use it as the maximum hover distance
            reachDistance = config.displayDistance;
        } else {
            // If displayDistance is 0 (unlimited), use a reasonable hover distance
            reachDistance = 32.0;
        }

        Vec3d endPos = playerPos.add(lookVec.multiply(reachDistance));

        // Check if the ray intersects with the entity's bounding box
        var hitResult = entityBox.expand(0.5).raycast(playerPos, endPos);

        if (hitResult.isEmpty()) {
            return false; // Ray doesn't hit the entity
        }

        // Check if there are blocks in the way
        assert client.world != null;
        var blockHitResult = client.world.raycast(
                new RaycastContext(
                        playerPos,
                        entityPos,  // Use entity position as the end point
                        RaycastContext.ShapeType.COLLIDER,
                        RaycastContext.FluidHandling.NONE,
                        client.player
                )
        );

        // If the block hit result is of type MISS, there are no blocks in the way
        // Otherwise, check if the distance to the block is greater than the distance to the entity
        if (blockHitResult.getType() != HitResult.Type.MISS) {
            double blockDist = blockHitResult.getPos().distanceTo(playerPos);
            double entityDist = entityPos.distanceTo(playerPos);

            // If block is closer than entity, the view is obstructed
            return !(blockDist < entityDist);
        }

        return true;
    }

    private static void renderItemNameTag(ItemEntity entity, MatrixStack matrices,
                                          VertexConsumerProvider vertexConsumers,
                                          MinecraftClient client, TextRenderer textRenderer,
                                          float tickDelta, NamedLootConfig.Profile config) {
        if(matrices == null) {
            return;
        }
        MutableText formattedText = null;
        ItemStack stack = entity.getStack();
        String name = stack.getName().getString();
        int count = stack.getCount();
        List<NamedLootConfig.AdvancedRule> rules = config.advancedRules;

        boolean advancedRuleApplied = false; // Flag to indicate if an advanced rule was applied

        // 1. First, try to match and apply Advanced Rules
        int i = 0;
        while (i < rules.size()) {
            NamedLootConfig.AdvancedRule leader = rules.get(i);
            // We still need to check ruleEnabled for the leader to apply its format
            // If the leader rule itself is disabled, we skip this whole group for formatting purposes.
            // However, we still need to process subsequent chained conditions to find the start of the next group.
            if (!leader.ruleEnabled) {
                int nextGroupStartIndex = i + 1;
                while (nextGroupStartIndex < rules.size() && (rules.get(nextGroupStartIndex).textFormat == null || rules.get(nextGroupStartIndex).textFormat.isEmpty())) {
                    nextGroupStartIndex++; // Skip chained conditions of a disabled leader
                }
                i = nextGroupStartIndex;
                continue; // Move to the next potential rule group
            }

            List<NamedLootConfig.AdvancedRule> groupConditions = new ArrayList<>();
            groupConditions.add(leader);
            int nextIndex = i + 1;
            while (nextIndex < rules.size() && (rules.get(nextIndex).textFormat == null || rules.get(nextIndex).textFormat.isEmpty())) {
                groupConditions.add(rules.get(nextIndex));
                nextIndex++;
            }

            boolean allConditionsMet = true;
            for (NamedLootConfig.AdvancedRule condition : groupConditions) {
                if (!checkCondition(condition, stack, name, count)) {
                    allConditionsMet = false;
                    break;
                }
            }

            if (allConditionsMet) {
                // If a rule matches AND is enabled, use its formatting and mark as applied
                formattedText = parseFormattedText(leader.textFormat, stack, String.valueOf(count), config);
                advancedRuleApplied = true;
                break; // Found a matching rule, stop checking
            }

            i = nextIndex;
        }

        // 2. If no Advanced Rule was applied, then fall back to Default/Automatic based on global 'enabled' flag
        if (!advancedRuleApplied) {
            // Check the profile's 'enabled' flag BEFORE applying default/automatic formatting
            if (!config.enabled) {
                return; // If profile disabled AND no advanced rule applied, do not render anything.
            }

            // Normal fallback to default/automatic if profile is enabled
            if (config.useManualFormatting) {
                formattedText = parseFormattedText(config.textFormat, stack, String.valueOf(count), config);
            } else {
                formattedText = createAutomaticFormattedText(stack, String.valueOf(count), config);
            }
        }


        matrices.push();

        // Use getLerpedPos for smoother interpolation
        Vec3d interpolatedPos = entity.getLerpedPos(tickDelta);

        // Set camera-relative position
        Vec3d cameraPos = client.gameRenderer.getCamera().getCameraPos();
        matrices.translate(
                interpolatedPos.x - cameraPos.x,
                interpolatedPos.y - cameraPos.y + entity.getHeight() + config.verticalOffset,
                interpolatedPos.z - cameraPos.z
        );

        // Face camera
        float cameraYaw = client.gameRenderer.getCamera().getYaw();
        float cameraPitch = client.gameRenderer.getCamera().getPitch();

        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-cameraYaw));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(cameraPitch));

        // Scale the text appropriately
        matrices.scale(-0.025F, -0.025F, -0.025F);

        float textOffset = -textRenderer.getWidth(formattedText) / 2.0F;

        // Check for detail visibility based on hover option and profile/rule enablement
        boolean shouldShowDetails = false;
        if (advancedRuleApplied) {
            shouldShowDetails = config.showDetails; // For advanced rules, fall back to profile showDetails
        } else if (config.enabled) { // Only if profile enabled
            shouldShowDetails = config.showDetails;
        }

        // If showDetailsOnlyOnHover is enabled, check if the player is looking at this entity
        if (shouldShowDetails && config.showDetailsOnlyOnHover) {
            shouldShowDetails = isPlayerLookingAt(client, entity, config);
        }

        // Get enchantment details if needed
        List<Text> details = new ArrayList<>();
        if (shouldShowDetails) { // Only attempt to get enchantments if details should be shown
            Set<RegistryEntry<Enchantment>> enchantmentEntries = EnchantmentHelper.getEnchantments(entity.getStack()).getEnchantments();
            for (RegistryEntry<Enchantment> enchantmentEntry : enchantmentEntries) {
                int level = EnchantmentHelper.getEnchantments(entity.getStack()).getLevel(enchantmentEntry);
                Text enchantmentName = Enchantment.getName(enchantmentEntry, level);
                details.add(enchantmentName);
            }
        }

        // Draw text with the configured layer type and background
        textRenderer.draw(
                formattedText,
                textOffset,
                shouldShowDetails && !details.isEmpty() ? -(details.size() * 10) - 10 : 0, // Adjust Y if details present
                0xFFFFFFFF, // Full brightness
                false,
                matrices.peek().getPositionMatrix(),
                vertexConsumers,
                config.useSeeThrough ?
                        TextRenderer.TextLayerType.SEE_THROUGH :
                        TextRenderer.TextLayerType.NORMAL,
                config.useBackgroundColor ?
                        config.backgroundColor :
                        0x00000000, // Background color if enabled, otherwise transparent
                0xF000F0 // Full brightness light
        );

        // Draw details background if needed, only if details should be shown
        if (shouldShowDetails && !details.isEmpty()) {
            if (config.useBackgroundColor && config.useDetailBackgroundBox) {
                int lineHeight = 10;
                int padding = 2;

                int maxWidth = details.stream()
                        .mapToInt(textRenderer::getWidth)
                        .max()
                        .orElse(0);

                float xOffset = textOffset - padding;
                float yOffset = -(details.size() * lineHeight);
                float width   = xOffset + maxWidth + padding * 2;
                float height  = yOffset + (details.size() * lineHeight) + padding;

                drawBackgroundBox(matrices, vertexConsumers, xOffset, yOffset, width, height,
                        config.detailBackgroundColor, config.useSeeThrough);
            }
        }

        // Render details if enabled and there are details to show
        if (shouldShowDetails && !details.isEmpty()) { // Check details.isEmpty() to prevent drawing empty space
            float yOffset = 0;
            int detailColor = 0xFFAAAAAA;

            for (Text detail : details) {
                textRenderer.draw(
                        detail,
                        textOffset,
                        -(details.size() * 10) + 2 + yOffset,
                        detailColor,
                        false,
                        matrices.peek().getPositionMatrix(),
                        vertexConsumers,
                        config.useSeeThrough ?
                                TextRenderer.TextLayerType.SEE_THROUGH :
                                TextRenderer.TextLayerType.NORMAL,
                        // Use detail background color if background enabled and not using box style
                        (config.useBackgroundColor && !config.useDetailBackgroundBox) ?
                                config.detailBackgroundColor : 0x00000000,
                        0xF000F0
                );
                yOffset += 10;
            }
        }
        matrices.pop();
    }

    /**
     * Evaluate a single condition against an item stack.
     *
     * <p>Supported conditions:</p>
     * <ul>
     *   <li>{@code "Contains"} – name contains value (case-insensitive)</li>
     *   <li>{@code "Count <"}, {@code "Count >"}, {@code "Count ="}</li>
     *   <li>{@code "Has Enchantment (with Level)"} – item has an enchantment
     *       matching {@code value} (by id or display name). If {@code value2}
     *       is set, the enchantment level must be &gt;= value2. Both fields
     *       optional: empty value = any enchantment, empty value2 = any level.</li>
     *   <li>{@code "Has Any Enchantment"} – item has at least one enchantment</li>
     *   <li>{@code "Rarity Is"} – rarity matches value (COMMON/UNCOMMON/RARE/EPIC)</li>
     *   <li>{@code "Item ID Is"} – exact item id equals value (e.g. minecraft:diamond)</li>
     *   <li>{@code "Item ID Contains"} – item id contains value (case-insensitive)</li>
     * </ul>
     */
    private static boolean checkCondition(NamedLootConfig.AdvancedRule rule, ItemStack stack, String name, int count) {
        // Empty values never match (prevents accidental catch-alls).
        if (rule.value == null) rule.value = "";
        if (rule.value2 == null) rule.value2 = "";
        if (rule.condition == null) rule.condition = "Contains";

        switch (rule.condition) {
            case "Contains":
                if (rule.value.isEmpty()) return false;
                return name.toLowerCase().contains(rule.value.toLowerCase());
            case "Count <":
                try { return count < Integer.parseInt(rule.value); }
                catch (NumberFormatException e) { return false; }
            case "Count >":
                try { return count > Integer.parseInt(rule.value); }
                catch (NumberFormatException e) { return false; }
            case "Count =":
                try { return count == Integer.parseInt(rule.value); }
                catch (NumberFormatException e) { return false; }
            case "Has Enchantment (with Level)": {
                // value = enchantment name/id (optional, empty = any)
                // value2 = min level (optional, empty = any level)
                String needle = rule.value.toLowerCase().trim();
                int minLevel = -1;
                if (!rule.value2.trim().isEmpty()) {
                    try { minLevel = Integer.parseInt(rule.value2.trim()); }
                    catch (NumberFormatException e) { minLevel = -1; }
                }
                var enchants = EnchantmentHelper.getEnchantments(stack);
                for (RegistryEntry<Enchantment> entry : enchants.getEnchantments()) {
                    // Check enchantment name match (if needle specified)
                    boolean nameMatch = needle.isEmpty();
                    if (!nameMatch) {
                        String id = entry.getIdAsString();
                        if (id != null && id.toLowerCase().contains(needle)) nameMatch = true;
                        if (!nameMatch) {
                            String display = Enchantment.getName(entry, enchants.getLevel(entry)).getString();
                            if (display != null && display.toLowerCase().contains(needle)) nameMatch = true;
                        }
                    }
                    if (!nameMatch) continue;
                    // Check level match (if minLevel specified)
                    if (minLevel < 0 || enchants.getLevel(entry) >= minLevel) {
                        return true;
                    }
                }
                return false;
            }
            // Legacy conditions (auto-migrated or old configs) — still supported
            case "Has Enchantment": {
                if (rule.value.isEmpty()) return false;
                String needle = rule.value.toLowerCase();
                var enchants = EnchantmentHelper.getEnchantments(stack);
                for (RegistryEntry<Enchantment> entry : enchants.getEnchantments()) {
                    String id = entry.getIdAsString();
                    if (id != null && id.toLowerCase().contains(needle)) return true;
                    String display = Enchantment.getName(entry, enchants.getLevel(entry)).getString();
                    if (display != null && display.toLowerCase().contains(needle)) return true;
                }
                return false;
            }
            case "Enchant Level >=": {
                int level;
                try { level = Integer.parseInt(rule.value); }
                catch (NumberFormatException e) { return false; }
                var enchants = EnchantmentHelper.getEnchantments(stack);
                for (RegistryEntry<Enchantment> entry : enchants.getEnchantments()) {
                    if (enchants.getLevel(entry) >= level) return true;
                }
                return false;
            }
            case "Has Any Enchantment": {
                return !EnchantmentHelper.getEnchantments(stack).isEmpty();
            }
            case "Rarity Is": {
                if (rule.value.isEmpty()) return false;
                try {
                    Rarity r = Rarity.valueOf(rule.value.toUpperCase());
                    return stack.getRarity() == r;
                } catch (IllegalArgumentException e) {
                    return false;
                }
            }
            case "Item ID Is": {
                if (rule.value.isEmpty()) return false;
                String id = Registries.ITEM.getId(stack.getItem()).toString();
                return id.equalsIgnoreCase(rule.value);
            }
            case "Item ID Contains": {
                if (rule.value.isEmpty()) return false;
                String id = Registries.ITEM.getId(stack.getItem()).toString();
                return id.toLowerCase().contains(rule.value.toLowerCase());
            }
        }
        return false;
    }


    private static void drawBackgroundBox(MatrixStack matrices, VertexConsumerProvider provider, float x1, float y1, float x2, float y2, int color, boolean useSeeThrough) {
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        // Select the appropriate RenderLayer based on the useSeeThrough setting
        RenderLayer layer = useSeeThrough ? RenderLayers.textBackgroundSeeThrough() : RenderLayers.textBackground();
        VertexConsumer buffer = provider.getBuffer(layer);

        // Draw the quad
        float red = (float)(color >> 16 & 255) / 255.0F;
        float green = (float)(color >> 8 & 255) / 255.0F;
        float blue = (float)(color & 255) / 255.0F;
        float alpha = (float)(color >> 24 & 255) / 255.0F; // Use alpha from the color

        buffer.vertex(matrix, x1, y2, -1).color(red, green, blue, alpha).light(0xF000F0); // Add light like text
        buffer.vertex(matrix, x2, y2, -1).color(red, green, blue, alpha).light(0xF000F0);
        buffer.vertex(matrix, x2, y1, -1).color(red, green, blue, alpha).light(0xF000F0);
        buffer.vertex(matrix, x1, y1, -1).color(red, green, blue, alpha).light(0xF000F0);
    }

    public static MutableText createAutomaticFormattedText(ItemStack itemStack, String countText) {
        return createAutomaticFormattedText(itemStack, countText, NamedLootClient.activeProfile);
    }

    public static MutableText createAutomaticFormattedText(ItemStack itemStack, String countText, NamedLootConfig.Profile config) {
        if (config == null) config = NamedLootClient.CONFIG.getDefaultProfile();
        MutableText formattedText = Text.literal("");
        String format = config.textFormat;

        // Set name color from configuration (will be used if conditions are not met)
        int configNameRed = (int)(config.nameRed * 255);
        int configNameGreen = (int)(config.nameGreen * 255);
        int configNameBlue = (int)(config.nameBlue * 255);
        int configNameColor = (configNameRed << 16) | (configNameGreen << 8) | configNameBlue;

        // Set count color
        int countRed = (int)(config.countRed * 255);
        int countGreen = (int)(config.countGreen * 255);
        int countBlue = (int)(config.countBlue * 255);
        int countColor = (countRed << 16) | (countGreen << 8) | countBlue;

        int currentIndex = 0;
        while (currentIndex < format.length()) {
            int nameIndex = format.indexOf("{name}", currentIndex);
            int countIndex = format.indexOf("{count}", currentIndex);

            int nextPlaceholderIndex = -1;
            String placeholderType = null;

            if (nameIndex != -1 && (countIndex == -1 || nameIndex < countIndex)) {
                nextPlaceholderIndex = nameIndex;
                placeholderType = "name";
            } else if (countIndex != -1) {
                nextPlaceholderIndex = countIndex;
                placeholderType = "count";
            }

            // If there are no more placeholders, add the remaining literal text
            if (nextPlaceholderIndex == -1) {
                formattedText.append(Text.literal(format.substring(currentIndex)));
                break;
            }

            // Add literal text before placeholder
            if (nextPlaceholderIndex > currentIndex) {
                formattedText.append(Text.literal(format.substring(currentIndex, nextPlaceholderIndex)));
            }

            if ("name".equals(placeholderType)) {
                if (!config.overrideItemColors) {
                    TextColor existingColor = itemStack.getName().getStyle().getColor();
                    boolean isCommon = itemStack.getRarity().equals(Rarity.COMMON);

                    if (existingColor != null && existingColor != TextColor.fromFormatting(Formatting.WHITE) || !isCommon) {
                        formattedText.append(itemStack.getFormattedName());
                    } else {
                        String plainName = itemStack.getName().getString();
                        Style nameStyle = Style.EMPTY.withColor(configNameColor);
                        if (config.nameBold) nameStyle = nameStyle.withBold(true);
                        if (config.nameItalic) nameStyle = nameStyle.withItalic(true);
                        if (config.nameUnderline) nameStyle = nameStyle.withUnderline(true);
                        if (config.nameStrikethrough) nameStyle = nameStyle.withStrikethrough(true);
                        formattedText.append(Text.literal(plainName).setStyle(nameStyle));
                    }
                } else {
                    String plainName = itemStack.getName().getString();
                    Style nameStyle = Style.EMPTY.withColor(configNameColor);
                    if (config.nameBold) nameStyle = nameStyle.withBold(true);
                    if (config.nameItalic) nameStyle = nameStyle.withItalic(true);
                    if (config.nameUnderline) nameStyle = nameStyle.withUnderline(true);
                    if (config.nameStrikethrough) nameStyle = nameStyle.withStrikethrough(true);
                    formattedText.append(Text.literal(plainName).setStyle(nameStyle));
                }
                currentIndex = nextPlaceholderIndex + "{name}".length();
            } else {
                // count
                Style countStyle = Style.EMPTY.withColor(countColor);
                if (config.countBold) countStyle = countStyle.withBold(true);
                if (config.countItalic) countStyle = countStyle.withItalic(true);
                if (config.countUnderline) countStyle = countStyle.withUnderline(true);
                if (config.countStrikethrough) countStyle = countStyle.withStrikethrough(true);
                formattedText.append(Text.literal(countText).setStyle(countStyle));
                currentIndex = nextPlaceholderIndex + "{count}".length();
            }
        }

        return formattedText;
    }

    public static MutableText parseFormattedText(String format, ItemStack itemStack, String countText) {
        return parseFormattedText(format, itemStack, countText, NamedLootClient.activeProfile);
    }

    public static MutableText parseFormattedText(String format, ItemStack itemStack, String countText, NamedLootConfig.Profile config) {
        if (config == null) config = NamedLootClient.CONFIG.getDefaultProfile();
        MutableText result = Text.literal("");
        Style currentStyle = Style.EMPTY;
        StringBuilder currentSegment = new StringBuilder();

        for (int i = 0; i < format.length(); i++) {
            char c = format.charAt(i);

            // Handle ampersand formatting codes
            if (c == '&' && i + 1 < format.length()) {
                if (!currentSegment.isEmpty()) {
                    result.append(Text.literal(currentSegment.toString()).setStyle(currentStyle));
                    currentSegment.setLength(0);
                }
                currentStyle = applyFormatCode(currentStyle, format.charAt(++i));
                continue;
            }

            // Check for placeholder start
            if (c == '{') {
                int placeholderEnd = format.indexOf('}', i);
                if (placeholderEnd != -1) {
                    String placeholder = format.substring(i, placeholderEnd + 1);

                    if (placeholder.equals("{name}")) {
                        result.append(Text.literal(currentSegment.toString()).setStyle(currentStyle));
                        currentSegment.setLength(0);

                        MutableText nameText;
                        if (!config.overrideItemColors &&
                                (itemStack.getName().getStyle().getColor() != null ||
                                        !itemStack.getRarity().equals(Rarity.COMMON))) {
                            nameText = itemStack.getFormattedName().copy();
                        } else {
                            nameText = Text.literal(itemStack.getName().getString()).setStyle(currentStyle);
                        }
                        result.append(nameText);
                        i = placeholderEnd;
                        continue;
                    } else if (placeholder.equals("{count}")) {
                        result.append(Text.literal(currentSegment.toString()).setStyle(currentStyle));
                        currentSegment.setLength(0);
                        result.append(Text.literal(countText).setStyle(currentStyle));
                        i = placeholderEnd;
                        continue;
                    }
                }
            }

            currentSegment.append(c);
        }

        // Add remaining text
        if (!currentSegment.isEmpty()) {
            result.append(Text.literal(currentSegment.toString()).setStyle(currentStyle));
        }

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
            case 'n' -> currentStyle.withUnderline(true);
            case 'o' -> currentStyle.withItalic(true);
            case 'r' -> Style.EMPTY;
            default -> currentStyle;
        };
    }

}
