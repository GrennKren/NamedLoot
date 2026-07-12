package com.namedloot.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.namedloot.NamedLoot;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.HashMap;

/**
 * Root configuration container for NamedLoot.
 *
 * <p>Starting with v1.1.0 the configuration is organised around <em>profiles</em>.
 * A {@link Profile} holds every rendering/style setting plus its own list of
 * advanced rules. The root config only stores:</p>
 * <ul>
 *   <li>{@link #profiles} – map of profile-name -> Profile (always contains a
 *       "default" entry)</li>
 *   <li>{@link #defaultProfileName} – which profile is used when no world/server
 *       binding matches</li>
 *   <li>{@link #bindings} – map of worldKey -> profileName</li>
 * </ul>
 *
 * <p>For backwards compatibility with v1.0.x config files, {@link #load()} will
 * detect a legacy file (one that still has top-level rendering fields instead of
 * a {@code profiles} map) and migrate it into a single "default" profile.</p>
 */
public class NamedLootConfig {

    /** Reserved profile name that is always present and cannot be deleted. */
    public static final String DEFAULT_PROFILE_KEY = "default";

    /** All known profiles, keyed by their unique identifier (e.g. "default"). */
    public Map<String, Profile> profiles = new LinkedHashMap<>();

    /** Which profile to fall back to when no world/server binding matches. */
    public String defaultProfileName = DEFAULT_PROFILE_KEY;

    /**
     * World/server bindings.
     * <p>Key format:
     * <ul>
     *   <li>Singleplayer: {@code "sp:<level-name>"}</li>
     *   <li>Multiplayer : {@code "mp:<ip>:<port>"} (or {@code "mp:<ip>"} if no port)</li>
     * </ul>
     * Value = profile name to use when entering that world/server.
     */
    public Map<String, String> bindings = new HashMap<>();

    public static class Profile {
        public String displayName = "Default";

        public boolean enabled = true;

        // Default values
        public float verticalOffset = 0.5F;
        public float displayDistance = 0.0F; // 0 means unlimited
        public String textFormat = "{name} &6&lx{count}";
        public String manualTextFormat = "{name} x{count}";
        public String automaticTextFormat = "{name} x{count}";

        // Colors for item name (white default)
        public float nameRed = 1.0F;
        public float nameGreen = 1.0F;
        public float nameBlue = 1.0F;

        // Colors for count (white default)
        public float countRed = 1.0F;
        public float countGreen = 1.0F;
        public float countBlue = 1.0F;

        // Text formatting
        public boolean useManualFormatting = true;
        public boolean overrideItemColors = false;

        // Text styles for name
        public boolean nameBold = false;
        public boolean nameItalic = false;
        public boolean nameUnderline = false;
        public boolean nameStrikethrough = false;

        // Text styles for count
        public boolean countBold = false;
        public boolean countItalic = false;
        public boolean countUnderline = false;
        public boolean countStrikethrough = false;

        // Background and rendering options
        public boolean useBackgroundColor = true;
        public int backgroundColor = 0x33000000; // 20% Semi-transparent black
        public boolean useDetailBackgroundBox = false;
        public int detailBackgroundColor = 0x33000000;
        public boolean useSeeThrough = true;
        public boolean showDetails = true;
        public boolean showDetailsOnlyOnHover = true;

        // Hover options
        public boolean showNameOnHover = false;

        public List<AdvancedRule> advancedRules = new ArrayList<>();

        /** Default constructor – leaves all defaults in place. */
        public Profile() {}

        /** Copy constructor – used by "Duplicate Profile". */
        public Profile(Profile other) {
            this.displayName = other.displayName;
            this.enabled = other.enabled;
            this.verticalOffset = other.verticalOffset;
            this.displayDistance = other.displayDistance;
            this.textFormat = other.textFormat;
            this.manualTextFormat = other.manualTextFormat;
            this.automaticTextFormat = other.automaticTextFormat;
            this.nameRed = other.nameRed;
            this.nameGreen = other.nameGreen;
            this.nameBlue = other.nameBlue;
            this.countRed = other.countRed;
            this.countGreen = other.countGreen;
            this.countBlue = other.countBlue;
            this.useManualFormatting = other.useManualFormatting;
            this.overrideItemColors = other.overrideItemColors;
            this.nameBold = other.nameBold;
            this.nameItalic = other.nameItalic;
            this.nameUnderline = other.nameUnderline;
            this.nameStrikethrough = other.nameStrikethrough;
            this.countBold = other.countBold;
            this.countItalic = other.countItalic;
            this.countUnderline = other.countUnderline;
            this.countStrikethrough = other.countStrikethrough;
            this.useBackgroundColor = other.useBackgroundColor;
            this.backgroundColor = other.backgroundColor;
            this.useDetailBackgroundBox = other.useDetailBackgroundBox;
            this.detailBackgroundColor = other.detailBackgroundColor;
            this.useSeeThrough = other.useSeeThrough;
            this.showDetails = other.showDetails;
            this.showDetailsOnlyOnHover = other.showDetailsOnlyOnHover;
            this.showNameOnHover = other.showNameOnHover;
            for (AdvancedRule r : other.advancedRules) {
                AdvancedRule copy = new AdvancedRule();
                copy.condition = r.condition;
                copy.value = r.value;
                copy.value2 = r.value2;
                copy.textFormat = r.textFormat;
                copy.ruleEnabled = r.ruleEnabled;
                this.advancedRules.add(copy);
            }
        }
    }

    /**
     * A single condition (or rule-group leader) inside an Advanced Rule set.
     *
     * <p>A rule <em>group</em> is a contiguous run of AdvancedRule entries where
     * only the first entry has a non-empty {@link #textFormat}; subsequent
     * entries are AND-ed conditions. This structure is preserved for backwards
     * compatibility with v1.0.x.</p>
     *
     * <p>New condition types added in v1.1.0:</p>
     * <ul>
     *   <li>{@code "Has Enchantment"} – item has the enchantment whose id or
     *       display name matches {@link #value}</li>
     *   <li>{@code "Enchant Level >="} – at least one enchantment on the item
     *       has level {@code >= value} (numeric)</li>
     *   <li>{@code "Has Any Enchantment"} – item has at least one enchantment
     *       (value ignored)</li>
     *   <li>{@code "Rarity Is"} – item rarity matches {@link #value}
     *       (COMMON/UNCOMMON/RARE/EPIC)</li>
     *   <li>{@code "Item ID Is"} – exact item id equals {@link #value}
     *       (e.g. "minecraft:diamond_sword")</li>
     *   <li>{@code "Item ID Contains"} – item id contains {@link #value}
     *       (case-insensitive)</li>
     * </ul>
     */
    public static class AdvancedRule {
        public String condition = "Contains";
        public String value = "";
        /** Second value field, used by "Has Enchantment (with Level)" for the min level. */
        public String value2 = "";
        public String textFormat = "{name} x{count}";
        public boolean ruleEnabled = true;

        public AdvancedRule() {}
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final File CONFIG_FILE = new File("config/namedloot.json");

    public static NamedLootConfig load() {
        NamedLootConfig config = new NamedLootConfig();

        if (CONFIG_FILE.exists()) {
            try (FileReader reader = new FileReader(CONFIG_FILE)) {
                JsonElement root = JsonParser.parseReader(reader);
                if (root != null && root.isJsonObject()) {
                    JsonObject obj = root.getAsJsonObject();

                    // Detect legacy v1.0.x config: it has top-level "textFormat"
                    // (or "enabled") and no/empty "profiles" map.
                    boolean isLegacy = obj.has("textFormat")
                            || (obj.has("enabled") && !obj.has("profiles"));
                    if (isLegacy) {
                        config = migrateLegacy(obj);
                    } else {
                        config = GSON.fromJson(root, NamedLootConfig.class);
                    }
                }
            } catch (Exception e) {
                NamedLoot.LOGGER.error("Failed to load NamedLoot config – falling back to defaults", e);
            }
        }

        // Make sure we always have a "default" profile.
        if (config.profiles == null) config.profiles = new LinkedHashMap<>();
        if (!config.profiles.containsKey(DEFAULT_PROFILE_KEY)) {
            config.profiles.put(DEFAULT_PROFILE_KEY, new Profile());
        }
        if (config.defaultProfileName == null || config.defaultProfileName.isEmpty()
                || !config.profiles.containsKey(config.defaultProfileName)) {
            config.defaultProfileName = DEFAULT_PROFILE_KEY;
        }
        if (config.bindings == null) config.bindings = new HashMap<>();

        // Migrate old condition types to the merged "Has Enchantment (with Level)".
        for (Profile p : config.profiles.values()) {
            if (p.advancedRules == null) continue;
            for (AdvancedRule r : p.advancedRules) {
                if (r.value2 == null) r.value2 = "";
                if ("Has Enchantment".equals(r.condition)) {
                    // Old "Has Enchantment" → new "Has Enchantment (with Level)" with empty level
                    r.condition = "Has Enchantment (with Level)";
                } else if ("Enchant Level >=".equals(r.condition)) {
                    // Old "Enchant Level >=" → new "Has Enchantment (with Level)"
                    // value was the level, move to value2; value (enchant name) stays empty
                    r.value2 = r.value;
                    r.value = "";
                    r.condition = "Has Enchantment (with Level)";
                }
            }
        }

        save(config); // Write back (normalises file format)
        return config;
    }

    /** Convert a v1.0.x top-level config into the new profile-based structure. */
    private static NamedLootConfig migrateLegacy(JsonObject obj) {
        NamedLootConfig config = new NamedLootConfig();
        Profile def = new Profile();
        config.profiles.put(DEFAULT_PROFILE_KEY, def);

        if (obj.has("enabled"))              def.enabled               = obj.get("enabled").getAsBoolean();
        if (obj.has("verticalOffset"))       def.verticalOffset        = obj.get("verticalOffset").getAsFloat();
        if (obj.has("displayDistance"))      def.displayDistance       = obj.get("displayDistance").getAsFloat();
        if (obj.has("textFormat"))           def.textFormat            = obj.get("textFormat").getAsString();
        if (obj.has("manualTextFormat"))     def.manualTextFormat      = obj.get("manualTextFormat").getAsString();
        if (obj.has("automaticTextFormat"))  def.automaticTextFormat   = obj.get("automaticTextFormat").getAsString();
        if (obj.has("nameRed"))              def.nameRed               = obj.get("nameRed").getAsFloat();
        if (obj.has("nameGreen"))            def.nameGreen             = obj.get("nameGreen").getAsFloat();
        if (obj.has("nameBlue"))             def.nameBlue              = obj.get("nameBlue").getAsFloat();
        if (obj.has("countRed"))             def.countRed              = obj.get("countRed").getAsFloat();
        if (obj.has("countGreen"))           def.countGreen            = obj.get("countGreen").getAsFloat();
        if (obj.has("countBlue"))            def.countBlue             = obj.get("countBlue").getAsFloat();
        if (obj.has("useManualFormatting"))  def.useManualFormatting   = obj.get("useManualFormatting").getAsBoolean();
        if (obj.has("overrideItemColors"))   def.overrideItemColors    = obj.get("overrideItemColors").getAsBoolean();
        if (obj.has("nameBold"))             def.nameBold              = obj.get("nameBold").getAsBoolean();
        if (obj.has("nameItalic"))           def.nameItalic            = obj.get("nameItalic").getAsBoolean();
        if (obj.has("nameUnderline"))        def.nameUnderline         = obj.get("nameUnderline").getAsBoolean();
        if (obj.has("nameStrikethrough"))    def.nameStrikethrough     = obj.get("nameStrikethrough").getAsBoolean();
        if (obj.has("countBold"))            def.countBold             = obj.get("countBold").getAsBoolean();
        if (obj.has("countItalic"))          def.countItalic           = obj.get("countItalic").getAsBoolean();
        if (obj.has("countUnderline"))       def.countUnderline        = obj.get("countUnderline").getAsBoolean();
        if (obj.has("countStrikethrough"))   def.countStrikethrough    = obj.get("countStrikethrough").getAsBoolean();
        if (obj.has("useBackgroundColor"))   def.useBackgroundColor    = obj.get("useBackgroundColor").getAsBoolean();
        if (obj.has("backgroundColor"))      def.backgroundColor       = obj.get("backgroundColor").getAsInt();
        if (obj.has("useDetailBackgroundBox")) def.useDetailBackgroundBox = obj.get("useDetailBackgroundBox").getAsBoolean();
        if (obj.has("detailBackgroundColor"))def.detailBackgroundColor = obj.get("detailBackgroundColor").getAsInt();
        if (obj.has("useSeeThrough"))        def.useSeeThrough         = obj.get("useSeeThrough").getAsBoolean();
        if (obj.has("showDetails"))          def.showDetails           = obj.get("showDetails").getAsBoolean();
        if (obj.has("showDetailsOnlyOnHover")) def.showDetailsOnlyOnHover = obj.get("showDetailsOnlyOnHover").getAsBoolean();
        if (obj.has("showNameOnHover"))      def.showNameOnHover       = obj.get("showNameOnHover").getAsBoolean();
        if (obj.has("advancedRules")) {
            java.lang.reflect.Type listType = new TypeToken<List<AdvancedRule>>(){}.getType();
            List<AdvancedRule> rules = GSON.fromJson(obj.get("advancedRules"), listType);
            if (rules != null) def.advancedRules.addAll(rules);
        }

        NamedLoot.LOGGER.info("Migrated legacy NamedLoot config (v1.0.x) into profile 'default'.");
        return config;
    }

    public static void save(NamedLootConfig config) {
        try {
            // Ensure the parent directory exists
            File parent = CONFIG_FILE.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();

            try (FileWriter writer = new FileWriter(CONFIG_FILE)) {
                GSON.toJson(config, writer);
            }
        } catch (IOException e) {
            NamedLoot.LOGGER.error("Failed to save config", e);
        }
    }

    /** Convenience accessor used by the rest of the mod. */
    public Profile getDefaultProfile() {
        Profile p = profiles.get(defaultProfileName);
        return p != null ? p : profiles.get(DEFAULT_PROFILE_KEY);
    }

    /** Get the profile bound to a world/server key, falling back to the default. */
    public Profile getProfileForBinding(String worldKey) {
        if (worldKey != null) {
            String bound = bindings.get(worldKey);
            if (bound != null) {
                Profile p = profiles.get(bound);
                if (p != null) return p;
            }
        }
        return getDefaultProfile();
    }
}
