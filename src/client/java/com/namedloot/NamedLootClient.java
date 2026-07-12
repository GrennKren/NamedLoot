package com.namedloot;

import com.namedloot.config.NamedLootConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.server.integrated.IntegratedServer;

/**
 * Client-side entrypoint.
 *
 * <p>Holds the loaded {@link NamedLootConfig} root and a reference to the
 * currently-active {@link NamedLootConfig.Profile}. The active profile is
 * resolved automatically when the player enters a world/server:</p>
 * <ul>
 *   <li>If a binding exists for the current world/server key, that profile
 *       is used.</li>
 *   <li>Otherwise the configured default profile is used.</li>
 * </ul>
 * <p>Renderer code should <em>always</em> read from
 * {@link #activeProfile} rather than from {@link #CONFIG} directly, because
 * {@code CONFIG} is the root container (it no longer has rendering fields on
 * it).</p>
 */
public class NamedLootClient implements ClientModInitializer {
        public static NamedLootConfig CONFIG;
        public static NamedLootConfig.Profile activeProfile;

        /** Human-readable label for the current world/server (for UI use). */
        public static String currentWorldLabel = "(not in world)";
        /** Internal key used for bindings (e.g. "sp:MyWorld" or "mp:example.com:25565"). */
        public static String currentWorldKey = null;

        @Override
        public void onInitializeClient() {
                // Load config
                CONFIG = NamedLootConfig.load();

                // Initialise activeProfile to the default profile – will be
                // re-resolved when the player enters a world/server.
                activeProfile = CONFIG.getDefaultProfile();

                // Register the world render event handler for AFTER_ENTITIES events
                WorldRenderEventHandler.registerEvents();

                // Resolve active profile on world join / disconnect.
                ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
                        resolveActiveProfile(client);
                });
                ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
                        currentWorldKey = null;
                        currentWorldLabel = "(not in world)";
                        activeProfile = CONFIG.getDefaultProfile();
                });

                NamedLoot.LOGGER.info("Initializing NamedLoot client features");
        }

        /**
         * Compute the current world/server key and select the matching profile.
         * Called on every ClientPlayConnectionEvents.JOIN.
         */
        public static void resolveActiveProfile(MinecraftClient client) {
                try {
                        IntegratedServer integrated = client.getServer();
                        if (integrated != null) {
                                // Singleplayer – use the world name (from SaveProperties) as the stable key.
                                String levelName = integrated.getSaveProperties().getLevelName();
                                currentWorldKey = "sp:" + levelName;
                                currentWorldLabel = "SP: " + levelName;
                        } else if (client.getNetworkHandler() != null && client.getCurrentServerEntry() != null) {
                                ServerInfo info = client.getCurrentServerEntry();
                                String address = info.address == null ? "" : info.address.trim();
                                currentWorldKey = "mp:" + address;
                                currentWorldLabel = "MP: " + (info.name == null || info.name.isEmpty() ? address : info.name);
                        } else {
                                currentWorldKey = null;
                                currentWorldLabel = "(not in world)";
                        }

                        if (currentWorldKey != null) {
                                activeProfile = CONFIG.getProfileForBinding(currentWorldKey);
                                String activeName = "?";
                                for (var entry : CONFIG.profiles.entrySet()) {
                                        if (entry.getValue() == activeProfile) {
                                                activeName = entry.getKey();
                                                break;
                                        }
                                }
                                NamedLoot.LOGGER.info("NamedLoot active profile: {} (world={})",
                                        activeName, currentWorldKey);
                        } else {
                                activeProfile = CONFIG.getDefaultProfile();
                        }
                } catch (Exception e) {
                        NamedLoot.LOGGER.warn("Failed to resolve NamedLoot active profile, using default", e);
                        activeProfile = CONFIG.getDefaultProfile();
                }
        }

        /**
         * Re-resolve the active profile. Called by the config screen after the
         * user changes the default profile or bindings.
         */
        public static void refreshActiveProfile() {
                resolveActiveProfile(MinecraftClient.getInstance());
        }

        public static void saveConfig() {
                NamedLootConfig.save(CONFIG);
        }
}
