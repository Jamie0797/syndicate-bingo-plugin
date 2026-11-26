package com.syndicatebingo;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.client.chat.ChatColorType;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ImageCapture;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.Text;
import net.runelite.http.api.loottracker.LootRecordType;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

@Slf4j
@PluginDescriptor(
	name = "Syndicate Bingo",
	description = "Syndicate clan bingo: flags drops that count for a tile, screenshots them and shows the event codeword",
	tags = {"bingo", "clan", "event", "syndicate", "screenshot"}
)
public class SyndicateBingoPlugin extends Plugin
{
	static final String BOARD_URL = "https://syndicate-bingo.netlify.app/api/board";

	private static final String COLLECTION_LOG_PREFIX = "New item added to your collection log:";
	/** Ticks to wait before the screenshot, so the drop and the chat line are both on screen. */
	private static final int SCREENSHOT_DELAY_TICKS = 2;
	/** A pet message is followed by its collection log line within a few ticks, which names the pet. */
	private static final int PET_NAME_WAIT_TICKS = 8;
	/** The same item seen as loot and as a new collection log slot is one drop. */
	private static final int SAME_DROP_TICKS = 10;
	private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(ZoneOffset.UTC);

	@Inject
	private Client client;

	@Inject
	private SyndicateBingoConfig config;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private BingoOverlay overlay;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ChatMessageManager chatMessageManager;

	@Inject
	private OkHttpClient okHttpClient;

	@Inject
	private Gson gson;

	@Inject
	private DrawManager drawManager;

	@Inject
	private ImageCapture imageCapture;

	@Inject
	private ScheduledExecutorService executor;

	private volatile BingoBoard board;

	/** Countdown (ticks) until the pending screenshot; -1 = none. */
	private int screenshotIn = -1;
	private String screenshotName;

	/** Ticks left to learn the name of a pet we just received; -1 = none pending. */
	private int petNameWait = -1;

	/** Recently flagged items (normalised name -> tick), to avoid flagging a drop twice. */
	private final Map<String, Integer> recentlyFlagged = new HashMap<>();
	private int tick;

	@Override
	protected void startUp() throws Exception
	{
		overlayManager.add(overlay);
		if (config.syncBoard())
		{
			fetchBoard();
		}
	}

	@Override
	protected void shutDown() throws Exception
	{
		overlayManager.remove(overlay);
		board = null;
		screenshotIn = -1;
		petNameWait = -1;
		recentlyFlagged.clear();
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!SyndicateBingoConfig.GROUP.equals(event.getGroup()) || !"syncBoard".equals(event.getKey()))
		{
			return;
		}
		if (config.syncBoard())
		{
			fetchBoard();
		}
		else
		{
			board = null;
		}
	}

	private void fetchBoard()
	{
		Request request = new Request.Builder().url(BOARD_URL).build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Bingo board download failed", e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (ResponseBody body = response.body())
				{
					if (!response.isSuccessful() || body == null)
					{
						log.debug("Bingo board download returned {}", response.code());
						return;
					}
					BingoBoard b = gson.fromJson(body.charStream(), BingoBoard.class);
					if (b != null && b.getTiles() != null && !b.getTiles().isEmpty())
					{
						board = b;
						log.debug("Loaded bingo board '{}' with {} tiles", b.getName(), b.getTiles().size());
					}
				}
				catch (Exception e)
				{
					log.debug("Bingo board could not be read", e);
				}
			}
		});
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event)
	{
		handleLoot(event.getItems());
	}

	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		// NPC loot is already handled by NpcLootReceived; this covers chests
		// (raids, Barrows, Moons, Gauntlet...) and other non-NPC sources.
		// PvP loot never counts.
		if (event.getType() == LootRecordType.NPC || event.getType() == LootRecordType.PLAYER)
		{
			return;
		}
		handleLoot(event.getItems());
	}

	private void handleLoot(Collection<ItemStack> items)
	{
		for (ItemStack stack : items)
		{
			int id = itemManager.canonicalize(stack.getId());
			String name = itemManager.getItemComposition(id).getName();
			flag(name, stack.getQuantity(), false);
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (event.getType() != ChatMessageType.GAMEMESSAGE && event.getType() != ChatMessageType.SPAM)
		{
			return;
		}
		String msg = Text.removeTags(event.getMessage());

		if (isPetMessage(msg))
		{
			petNameWait = PET_NAME_WAIT_TICKS;
			return;
		}

		if (msg.startsWith(COLLECTION_LOG_PREFIX))
		{
			String item = msg.substring(COLLECTION_LOG_PREFIX.length()).trim();
			boolean pet = petNameWait >= 0;
			if (pet)
			{
				petNameWait = -1;
			}
			flag(item, 1, pet);
		}
	}

	static boolean isPetMessage(String msg)
	{
		// The "would have been followed" variant means a duplicate pet that was not received.
		return msg.startsWith("You have a funny feeling like you're being followed")
			|| msg.startsWith("You feel something weird sneaking into your backpack");
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		tick++;

		if (petNameWait > 0)
		{
			petNameWait--;
		}
		else if (petNameWait == 0)
		{
			// No collection log line arrived (duplicate pet, or the game setting is off).
			petNameWait = -1;
			BingoBoard b = activeBoard();
			if (b != null)
			{
				b.getTiles().stream().filter(BingoBoard.Tile::isAnyPet).findFirst().ifPresent(t ->
					announce("Pet received, but its name is unknown. Turn on the game's collection log"
						+ " notification so pets are named. Tile " + t.getId() + " may count: screenshot it.", "Pet"));
			}
		}

		if (screenshotIn > 0)
		{
			screenshotIn--;
		}
		else if (screenshotIn == 0)
		{
			screenshotIn = -1;
			takeScreenshot(screenshotName);
		}

		for (Iterator<Map.Entry<String, Integer>> it = recentlyFlagged.entrySet().iterator(); it.hasNext(); )
		{
			if (tick - it.next().getValue() > SAME_DROP_TICKS)
			{
				it.remove();
			}
		}
	}

	private BingoBoard activeBoard()
	{
		BingoBoard b = board;
		if (b == null)
		{
			return null;
		}
		if (config.onlyDuringEvent() && !b.isRunning(Instant.now()))
		{
			return null;
		}
		return b;
	}

	static boolean isTestItem(String testItem, String itemName)
	{
		String want = BingoBoard.norm(testItem);
		return !want.isEmpty() && want.equals(BingoBoard.norm(itemName));
	}

	private void flag(String itemName, int quantity, boolean isPet)
	{
		List<String> labels = new ArrayList<>();
		if (isTestItem(config.testItem(), itemName))
		{
			labels.add("the TEST tile (Test item setting)");
		}
		BingoBoard b = activeBoard();
		if (b != null)
		{
			for (BingoBoard.Tile t : b.matches(itemName, isPet))
			{
				labels.add("tile " + t.getId() + " " + t.getName() + (t.getNeeded() > 1 ? " (counts towards " + t.getNeeded() + ")" : ""));
			}
		}
		if (labels.isEmpty())
		{
			return;
		}
		String key = BingoBoard.norm(itemName);
		if (recentlyFlagged.containsKey(key))
		{
			return; // loot already flagged; this is its collection log line
		}
		recentlyFlagged.put(key, tick);

		String item = (quantity > 1 ? quantity + " x " : "") + itemName;
		announce(item + " counts for " + String.join(" and ", labels) + ". Screenshot taken.", itemName);
	}

	private void announce(String text, String screenshotLabel)
	{
		String message = new ChatMessageBuilder()
			.append(ChatColorType.HIGHLIGHT)
			.append("Syndicate Bingo: ")
			.append(ChatColorType.NORMAL)
			.append(text)
			.build();
		chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatMessageType.GAMEMESSAGE)
			.runeLiteFormattedMessage(message)
			.build());

		if (config.screenshots())
		{
			screenshotName = "Bingo " + screenshotLabel.replaceAll("[^A-Za-z0-9 '()-]", "") + " " + FILE_TIME.format(Instant.now());
			screenshotIn = SCREENSHOT_DELAY_TICKS;
		}
	}

	private void takeScreenshot(String fileName)
	{
		drawManager.requestNextFrameListener(image ->
			executor.execute(() ->
				imageCapture.saveScreenshot(ImageUtil.bufferedImageFromImage(image), fileName, "Syndicate Bingo", true, false)));
	}

	@Provides
	SyndicateBingoConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(SyndicateBingoConfig.class);
	}
}
