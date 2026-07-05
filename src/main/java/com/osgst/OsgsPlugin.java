/*
 * Copyright (c) 2026, Golddcaleb
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES ARE DISCLAIMED. IN NO EVENT SHALL THE
 * COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, ETC.
 */
package com.osgst;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.inject.Provides;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import okhttp3.OkHttpClient;

@Slf4j
@PluginDescriptor(
	name = "OSRS Game Session Tracker",
	description = "Sends boss kills and loot to your personal Firebase for the OSRS Game Session Tracker web tool",
	tags = {"loot", "kills", "tracker", "session", "game", "night"}
)
public class OsgsPlugin extends Plugin
{
	/** Firebase paths, all under gamenight/plugin/ — the existing tool data is never touched. */
	private static final String PATH_TIMELINE = "gamenight/plugin/timeline";
	private static final String PATH_START_MARKER = "gamenight/plugin/session/startMarker";
	private static final String PATH_PRESENCE = "gamenight/plugin/presence";

	private static final long HEARTBEAT_SECONDS = 60L;

	/** "Your Kree'arra kill count is: 47." */
	static final Pattern KILL_COUNT_PATTERN = Pattern.compile("Your (.+) kill count is: (\\d+)\\.");

	/** The 16 presets from the web tool. "Custom" is a placeholder and never matches chat. */
	private static final List<String> BOSS_NAMES = Arrays.asList(
		"Kree'arra",
		"Vet'ion",
		"Vorkath",
		"Zulrah",
		"Tormented Demon",
		"Abyssal Sire",
		"Cerberus",
		"General Graardor",
		"Kraken",
		"TzTok-Jad",
		"Sarachnis",
		"Chaos Elemental",
		"Dagannoth Rex",
		"Corporeal Beast",
		"Nightmare",
		"Custom"
	);

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private OsgsConfig config;

	@Inject
	private ConfigManager configManager;

	@Inject
	private ItemManager itemManager;

	@Inject
	private OkHttpClient okHttpClient;

	/** Lowercase in-game name -> canonical display name used in Firebase. Rebuilt on config change. */
	private final Map<String, String> trackedBosses = new HashMap<>();

	private volatile FirebaseClient firebase;
	private volatile String playerName;

	private ScheduledExecutorService heartbeatExecutor;
	private ScheduledFuture<?> heartbeatFuture;

	@Provides
	OsgsConfig provideConfig(ConfigManager manager)
	{
		return manager.getConfig(OsgsConfig.class);
	}

	@Override
	protected void startUp()
	{
		rebuildBosses();
		rebuildFirebase();
		resolvePlayerName();

		heartbeatExecutor = Executors.newSingleThreadScheduledExecutor();
		heartbeatFuture = heartbeatExecutor.scheduleAtFixedRate(
			this::sendHeartbeat, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);

		if (firebase == null || !firebase.isConfigured())
		{
			log.warn("OSGST: no Firebase URL configured — sending is disabled until one is set.");
		}
		log.info("OSRS Game Session Tracker started");
	}

	@Override
	protected void shutDown()
	{
		if (heartbeatFuture != null)
		{
			heartbeatFuture.cancel(true);
			heartbeatFuture = null;
		}
		if (heartbeatExecutor != null)
		{
			heartbeatExecutor.shutdownNow();
			heartbeatExecutor = null;
		}
		trackedBosses.clear();
		firebase = null;
		playerName = null;
		log.info("OSRS Game Session Tracker stopped");
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!OsgsConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}

		switch (event.getKey())
		{
			case "firebaseUrl":
			case "firebaseSecret":
				rebuildFirebase();
				break;
			case "customBosses":
				rebuildBosses();
				break;
			case "playerName":
				resolvePlayerName();
				break;
			case "markSessionStart":
				if (Boolean.parseBoolean(event.getNewValue()))
				{
					markSessionStart();
					// Reset the checkbox so it behaves like a momentary button.
					configManager.setConfiguration(OsgsConfig.GROUP, "markSessionStart", false);
				}
				break;
			default:
				break;
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			resolvePlayerName();
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (!config.trackingEnabled())
		{
			return;
		}

		final Matcher matcher = KILL_COUNT_PATTERN.matcher(event.getMessage());
		if (!matcher.find())
		{
			return;
		}

		final String canonical = normalizeBoss(matcher.group(1));
		if (canonical == null)
		{
			return;
		}

		final int kc;
		try
		{
			kc = Integer.parseInt(matcher.group(2));
		}
		catch (NumberFormatException e)
		{
			return;
		}

		final JsonObject payload = new JsonObject();
		payload.addProperty("type", "kill");
		payload.addProperty("player", playerName);
		payload.addProperty("bossName", canonical);
		payload.addProperty("ts", System.currentTimeMillis());
		payload.addProperty("kc", kc);
		postTimeline(payload);
	}

	// NPC/boss kills fire NpcLootReceived (from LootManager). This is the main path for the presets.
	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event)
	{
		if (event.getNpc() != null)
		{
			handleLoot(event.getNpc().getName(), event.getItems());
		}
	}

	// LootReceived covers event/chest-style sources (raids, Barrows, etc.) that don't post NpcLootReceived.
	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		handleLoot(event.getName(), event.getItems());
	}

	/**
	 * Shared handler for both loot events. Runs on the client thread (both events are posted there),
	 * so {@link ItemManager#getItemComposition(int)} is safe to call directly.
	 */
	private void handleLoot(String sourceName, Collection<ItemStack> stacks)
	{
		if (!config.trackingEnabled())
		{
			return;
		}

		final String canonical = normalizeBoss(sourceName);
		if (canonical == null)
		{
			// Only track loot from known bosses; skips skilling/pickpocket/etc.
			return;
		}

		final JsonArray items = new JsonArray();
		for (ItemStack stack : stacks)
		{
			final int id = stack.getId();
			final int qty = stack.getQuantity();
			final String name = itemManager.getItemComposition(id).getName();
			final long gp = (long) itemManager.getItemPrice(id) * qty;

			final JsonObject item = new JsonObject();
			item.addProperty("name", name);
			item.addProperty("qty", qty);
			item.addProperty("gp", gp);
			items.add(item);
		}

		if (items.size() == 0)
		{
			return;
		}

		final JsonObject payload = new JsonObject();
		payload.addProperty("type", "loot");
		payload.addProperty("player", playerName);
		payload.addProperty("bossName", canonical);
		payload.addProperty("ts", System.currentTimeMillis());
		payload.add("items", items);
		postTimeline(payload);
	}

	private void postTimeline(JsonObject payload)
	{
		if (playerName == null)
		{
			return;
		}
		final FirebaseClient fb = firebase;
		if (fb == null || !fb.isConfigured())
		{
			return;
		}
		fb.post(PATH_TIMELINE, payload.toString());
	}

	private void sendHeartbeat()
	{
		if (!config.trackingEnabled() || !config.presenceEnabled())
		{
			return;
		}
		final String name = playerName;
		if (name == null)
		{
			return;
		}
		final FirebaseClient fb = firebase;
		if (fb == null || !fb.isConfigured())
		{
			return;
		}
		fb.put(PATH_PRESENCE + "/" + sanitizeKey(name), Long.toString(System.currentTimeMillis()));
	}

	private void markSessionStart()
	{
		final FirebaseClient fb = firebase;
		if (fb == null || !fb.isConfigured())
		{
			sendChatMessage("Set a Firebase URL before marking a session start.");
			return;
		}
		fb.put(PATH_START_MARKER, Long.toString(System.currentTimeMillis()));
		sendChatMessage("Game session start marked.");
	}

	/**
	 * Resolves and caches the reported player name (config override, else logged-in display name).
	 * Reads game state, so it must run on the client thread.
	 */
	private void resolvePlayerName()
	{
		final String override = config.playerName().trim();
		if (!override.isEmpty())
		{
			playerName = override;
			return;
		}

		clientThread.invoke(() ->
		{
			final Player local = client.getLocalPlayer();
			if (local != null && local.getName() != null)
			{
				playerName = local.getName();
			}
		});
	}

	private void rebuildFirebase()
	{
		firebase = new FirebaseClient(okHttpClient, config.firebaseUrl(), config.firebaseSecret());
	}

	private void rebuildBosses()
	{
		trackedBosses.clear();
		trackedBosses.putAll(buildTrackedBosses(config.customBosses()));
	}

	/**
	 * Builds the lowercase-name -> canonical-name lookup from the built-in presets plus a
	 * comma-separated list of custom names. Pure and static so it can be unit tested.
	 */
	static Map<String, String> buildTrackedBosses(String customCsv)
	{
		final Map<String, String> tracked = new HashMap<>();
		for (String preset : BOSS_NAMES)
		{
			if (!"Custom".equalsIgnoreCase(preset))
			{
				tracked.put(preset.toLowerCase(), preset);
			}
		}
		if (customCsv != null)
		{
			for (String custom : customCsv.split(","))
			{
				final String trimmed = custom.trim();
				if (!trimmed.isEmpty())
				{
					tracked.put(trimmed.toLowerCase(), trimmed);
				}
			}
		}
		return tracked;
	}

	/**
	 * Case-insensitive lookup of a raw in-game name against a tracked list.
	 * Returns the canonical display name, or null if the source is not tracked.
	 */
	@Nullable
	static String normalizeBoss(Map<String, String> tracked, @Nullable String raw)
	{
		if (raw == null)
		{
			return null;
		}
		return tracked.get(raw.trim().toLowerCase());
	}

	@Nullable
	private String normalizeBoss(@Nullable String raw)
	{
		return normalizeBoss(trackedBosses, raw);
	}

	private void sendChatMessage(String message)
	{
		clientThread.invoke(() ->
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "[OSGST] " + message, null));
	}

	/** Firebase keys may not contain . # $ [ ] / — replace anything unusual so presence paths are valid. */
	private static String sanitizeKey(String name)
	{
		// OSRS display names use a non-breaking space (U+00A0); normalise it to a plain space.
		return name.replace((char) 0xA0, ' ').replaceAll("[.#$\\[\\]/]", "_");
	}
}
