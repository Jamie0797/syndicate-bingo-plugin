package com.syndicatebingo;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.inject.Inject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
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
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.NavigationButton;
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
	name = "The Syndicate",
	description = "Syndicate clan bingo: flags drops that count for a tile, screenshots them and shows the event codeword",
	tags = {"bingo", "clan", "event", "syndicate", "screenshot"}
)
public class SyndicateBingoPlugin extends Plugin
{
	private static final String COLLECTION_LOG_PREFIX = "New item added to your collection log:";
	/** Ticks to wait before the screenshot, so the drop and the chat line are both on screen. */
	private static final int SCREENSHOT_DELAY_TICKS = 2;
	/** A pet message does not name the pet; the clan broadcast and the collection log line around it do. */
	private static final int PET_NAME_WAIT_TICKS = 8;
	/** With a collection log line in hand, how long to still wait for the broadcast, which is the surer of the two. */
	private static final int PET_BROADCAST_WAIT_TICKS = 3;
	/** Messages about a pet this close together are all the same pet. */
	private static final int SAME_PET_TICKS = 20;
	private static final Pattern PET_BROADCAST = Pattern.compile("^(.+?) (?:has a funny feeling like (?:he's|she's|they're) being followed"
		+ "|feels something weird sneaking into (?:his|her|their) backpack): (.+?)(?: at .*)?\\.?$");
	/**
	 * The game's clan broadcast for a valuable drop, the one TrackScape reads: "Name received a drop: Item (1,234 coins).",
	 * "received special loot from a raid: ..." or "received a clue item: ...", with "3 x " in front for a stack.
	 */
	private static final Pattern LOOT_BROADCAST = Pattern.compile("^(.+?) received (?:a drop|special loot from a raid|a clue item): "
		+ "(?:([\\d,]+) x )?(.+?)(?: \\([\\d,]+ coins?\\))?\\.?$");
	/** Ticks a loot broadcast waits, so the loot itself (if RuneLite saw it) is counted instead. */
	private static final int BROADCAST_WAIT_TICKS = 3;
	/** The same item seen as loot and as a new collection log slot is one drop. */
	private static final int SAME_DROP_TICKS = 10;
	/** How long a collection log line waits for its loot, so both make one chat line. */
	private static final int HELD_LINE_TICKS = 3;
	/** How often the board is re-read while connected (it is small and cached by the site). */
	private static final long REFRESH_MS = 10 * 60 * 1000L;
	/** Faster re-read while waiting for something: a failed download, or the codeword at the start. */
	private static final long RETRY_MS = 60 * 1000L;
	static final DateTimeFormatter START_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC);
	private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(ZoneOffset.UTC);

	enum Status
	{
		/** "Connect to The Syndicate" is off. */
		OFF,
		CONNECTING,
		/** Connected, but no bingo is scheduled on the site. */
		NO_EVENT,
		/** The site could not be reached; retrying. */
		FAILED,
		READY
	}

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

	@Inject
	private DropSender sender;

	@Inject
	private PointsSender points;

	@Inject
	private BingoPopupOverlay popups;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private ConfigManager configManager;

	private BingoPanel panel;
	private NavigationButton navButton;
	/** Latest team progress from the site (own team only). */
	private volatile DropSender.Progress teamProgress;
	/**
	 * What the next team update is compared with to find teammates' new tiles. Null after a
	 * logout: the first update after logging in is loaded quietly, so nothing that happened
	 * while the player was away pops up.
	 */
	private volatile DropSender.Progress popupBaseline;
	/** Quantities added locally to set tiles since the last progress from the site. */
	private final Map<Integer, Integer> localAdded = new HashMap<>();

	@Getter
	private volatile BingoBoard board;
	@Getter
	private volatile Status status = Status.OFF;
	private volatile boolean fetching;
	private volatile long lastFetchMs;
	/** Tell the player the outcome of the next download (set when they connect). */
	private volatile boolean announceNextFetch;
	/** Chat lines produced off the client thread, posted on the next tick once logged in. */
	private final Queue<String> pendingChat = new ConcurrentLinkedQueue<>();
	private boolean remindedToConnect;
	/** The RSN this session has registered with the site (null = not yet). */
	private volatile String registeredRsn;
	/** Tiles the player's team has already completed (from the site), for event doneSlug. */
	private volatile Set<Integer> doneTiles = Collections.emptySet();
	private volatile String doneSlug;
	private volatile long lastProgressMs;
	/** Full team progress re-read as a fallback; normally the change check triggers it. */
	private static final long PROGRESS_MS = 5 * 60 * 1000L;
	/** How often to ask whether anything changed (cheap, cached by the site's CDN). */
	private static final long CHANGED_MS = 15 * 1000L;
	private long lastChangedCheckMs;
	private volatile String lastChangedStamp;
	/** Drops waiting for the next screenshot before they are sent. */
	private final List<DropSender.Drop> awaitingShot = new ArrayList<>();

	/** Countdown (ticks) until the pending screenshot; -1 = none. */
	private int screenshotIn = -1;
	private String screenshotName;

	/** Ticks left to learn the name of a pet we just received; -1 = none pending. */
	private int petNameWait = -1;
	/** Collection log lines seen while waiting: the pet, or something else from the same kill. */
	private final List<String> petCandidates = new ArrayList<>();
	/** The last pet handled, so its other messages are not taken for another one. */
	private String lastPet = "";
	private int lastPetTick = -SAME_PET_TICKS - 1;

	/** Recently flagged loot (normalised name -> tick), to pair it with its collection log line. */
	private final Map<String, Integer> recentLoot = new HashMap<>();
	/** Recently flagged collection log lines (normalised name -> tick). */
	private final Map<String, Integer> recentCollog = new HashMap<>();
	/** Every item RuneLite reported as loot lately, wanted or not (normalised name -> tick). */
	private final Map<String, Integer> recentAnyLoot = new HashMap<>();
	/** Loot broadcasts about this player, waiting a few ticks in case RuneLite reports the loot itself. */
	private final List<BroadcastLoot> pendingBroadcasts = new ArrayList<>();
	private int tick;

	/** Finished drop lines (bingo and clan points in one), posted on the next tick. */
	private final Queue<String> dropChat = new ConcurrentLinkedQueue<>();
	/** Lines for new collection log slots, held a moment so they can join the loot's line (name -> line). */
	private final Map<String, DropLine> heldLines = new HashMap<>();
	/** Drop points: chat lines from the points server, posted on the next tick. */
	private final Queue<String> pointsChat = new ConcurrentLinkedQueue<>();
	/** A link code was entered: link the logged-in account on the next tick. */
	private volatile boolean linkPending;
	/** Accounts already reminded this session that they are not linked for points. */
	private final Set<Long> pointsReminded = new HashSet<>();

	@Override
	protected void startUp() throws Exception
	{
		points.setChat(pointsChat::add);
		points.setDropChat(dropChat::add);
		linkPending = !config.pointsCode().trim().isEmpty();
		overlayManager.add(overlay);
		overlayManager.add(popups);
		panel = new BingoPanel(this::refreshProgress, itemManager::getImage);
		navButton = NavigationButton.builder()
			.tooltip("The Syndicate")
			.icon(icon())
			.priority(8)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
		sender.setChat(pendingChat::add);
		sender.setProgressListener(this::progressReceived);
		if (config.connect())
		{
			connect();
		}
	}

	@Override
	protected void shutDown() throws Exception
	{
		overlayManager.remove(overlay);
		overlayManager.remove(popups);
		forgetPopups();
		clientToolbar.removeNavigation(navButton);
		teamProgress = null;
		localAdded.clear();
		board = null;
		status = Status.OFF;
		pendingChat.clear();
		remindedToConnect = false;
		registeredRsn = null;
		doneTiles = Collections.emptySet();
		doneSlug = null;
		awaitingShot.clear();
		sender.clear();
		screenshotIn = -1;
		petNameWait = -1;
		petCandidates.clear();
		recentLoot.clear();
		recentCollog.clear();
		points.clear();
		pointsChat.clear();
		dropChat.clear();
		heldLines.clear();
		pointsReminded.clear();
		linkPending = false;
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (SyndicateBingoConfig.GROUP.equals(event.getGroup())
			&& ("pointsCode".equals(event.getKey()) || "points".equals(event.getKey())))
		{
			linkPending = !config.pointsCode().trim().isEmpty();
			return;
		}
		if (!SyndicateBingoConfig.GROUP.equals(event.getGroup())
			|| !("connect".equals(event.getKey()) || "practiceBoard".equals(event.getKey())))
		{
			return;
		}
		if (config.connect())
		{
			connect();
		}
		else
		{
			board = null;
			status = Status.OFF;
			teamProgress = null;
			forgetPopups();
			SwingUtilities.invokeLater(() -> panel.showMessage(
				"Turn on 'Connect to The Syndicate' in the plugin settings to see your team's board."));
		}
	}

	/** Drops waiting popups, and loads the next team update without any. */
	private void forgetPopups()
	{
		popupBaseline = null;
		popups.clear();
	}

	/** Re-read team progress on the next tick (sidebar Refresh button). */
	private void refreshProgress()
	{
		lastProgressMs = 0;
	}

	private static java.awt.image.BufferedImage icon()
	{
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(new Color(0x9B, 0x1C, 0x2E));
		g.fillRoundRect(0, 0, 16, 16, 4, 4);
		g.setColor(Color.WHITE);
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
		g.drawString("B", 4, 13);
		g.dispose();
		return img;
	}

	private void connect()
	{
		status = Status.CONNECTING;
		registeredRsn = null; // link the RSN again on the next tick
		announceNextFetch = true;
		fetchBoard();
	}

	private void fetchBoard()
	{
		if (fetching)
		{
			return;
		}
		fetching = true;
		lastFetchMs = System.currentTimeMillis();
		String url = DropSender.SITE + "/api/board";
		Request request = new Request.Builder().url(url).build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Bingo board download failed", e);
				failed();
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (ResponseBody body = response.body())
				{
					if (response.code() == 404)
					{
						// The site is up but no bingo is scheduled.
						loaded(null);
						return;
					}
					if (!response.isSuccessful() || body == null)
					{
						log.debug("Bingo board download returned {}", response.code());
						failed();
						return;
					}
					BingoBoard b = gson.fromJson(body.charStream(), BingoBoard.class);
					if (b == null || b.getTiles() == null || b.getTiles().isEmpty())
					{
						failed();
						return;
					}
					log.debug("Loaded bingo board '{}' with {} tiles", b.getName(), b.getTiles().size());
					loaded(b);
				}
				catch (Exception e)
				{
					log.debug("Bingo board could not be read", e);
					failed();
				}
			}
		});
	}

	private void loaded(BingoBoard b)
	{
		fetching = false;
		if (!config.connect())
		{
			return; // switched off while the download was in flight
		}
		board = b;
		status = b == null ? Status.NO_EVENT : Status.READY;
		if (b == null)
		{
			SwingUtilities.invokeLater(() -> panel.showMessage("No bingo is scheduled right now."));
		}
		else if (teamProgress == null)
		{
			SwingUtilities.invokeLater(() -> panel.showMessage("Loading your team's board..."));
		}
		if (announceNextFetch)
		{
			announceNextFetch = false;
			pendingChat.add(connectedMessage(b, Instant.now()));
		}
	}

	private void failed()
	{
		fetching = false;
		if (!config.connect())
		{
			return;
		}
		if (board == null)
		{
			status = Status.FAILED;
		}
		if (announceNextFetch)
		{
			announceNextFetch = false;
			pendingChat.add("Could not reach the bingo site. It will keep trying in the background.");
		}
	}

	static String connectedMessage(BingoBoard b, Instant now)
	{
		if (b == null)
		{
			return "Connected. No bingo is scheduled right now.";
		}
		String base = "Connected to " + b.getName() + " (" + b.getTiles().size() + " tiles). ";
		if (b.isRunning(now))
		{
			return base + "The event is live.";
		}
		if (b.hasEnded(now))
		{
			return base + "This event has finished.";
		}
		Instant start = b.startInstant();
		return base + (start == null ? "" : "Starts " + START_TIME.format(start) + ". The codeword appears on screen when it starts.");
	}

	/** The codeword to show: the site's, which it only sends while the event runs. */
	String codeword()
	{
		BingoBoard b = board;
		if (b != null && b.getCodeword() != null && !b.getCodeword().trim().isEmpty())
		{
			return b.getCodeword().trim();
		}
		return "";
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGIN_SCREEN)
		{
			registeredRsn = null; // may log in on another account
			forgetPopups();
		}
		if (event.getGameState() == GameState.LOGGED_IN && !config.connect() && !remindedToConnect)
		{
			remindedToConnect = true;
			pendingChat.add("Not connected. To take part, turn on 'Connect to The Syndicate' in this plugin's settings.");
		}
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event)
	{
		handleLoot(event.getItems(), event.getNpc().getName());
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
		handleLoot(event.getItems(), event.getName());
	}

	private void handleLoot(Collection<ItemStack> items, String source)
	{
		for (ItemStack stack : items)
		{
			int id = itemManager.canonicalize(stack.getId());
			String name = itemManager.getItemComposition(id).getName();
			recentAnyLoot.put(BingoBoard.norm(name), tick);
			handleItem(id, name, stack.getQuantity(), source);
		}
	}

	/** One item of loot: the bingo (flag) and drop points. id is -1 when only the name is known. */
	private void handleItem(int id, String name, int quantity, String source)
	{
		DropLine line = flag(name, quantity, false, false, id);
		if (line == null)
		{
			line = new DropLine(myName(), DropLine.item(name, quantity), 0, Collections.emptyList());
		}
		// The points server answers with the clan points, so its reply posts the line.
		if (!sendPoints(id, name, quantity, source, line) && line.isBingo())
		{
			dropChat.add(line.text(0));
		}
	}

	/**
	 * Raid chests, clue caskets, the Unsired and other non-NPC loot reach plugins only through RuneLite's
	 * Loot Tracker plugin. When a player has turned it off, the game's clan broadcast about their drop is
	 * used instead, as TrackScape does. (With it on, the loot itself is used and broadcasts are ignored.)
	 */
	private boolean lootTrackerOff()
	{
		return "false".equals(configManager.getConfiguration("runelite", "loottrackerplugin"));
	}

	/** A loot broadcast about this player whose loot RuneLite did not report: count it from the broadcast. */
	private void broadcastLoot(BroadcastLoot loot)
	{
		if (recentAnyLoot.containsKey(BingoBoard.norm(loot.item)))
		{
			return; // RuneLite reported the loot itself
		}
		int id = itemManager.search(loot.item).stream()
			.filter(p -> p.getName().equalsIgnoreCase(loot.item))
			.mapToInt(p -> itemManager.canonicalize(p.getId()))
			.findFirst().orElse(-1);
		handleItem(id, loot.item, loot.quantity, "");
	}

	static final class BroadcastLoot
	{
		final String item;
		final int quantity;
		int wait = BROADCAST_WAIT_TICKS;

		BroadcastLoot(String item, int quantity)
		{
			this.item = item;
			this.quantity = quantity;
		}
	}

	/** The item if this clan broadcast says that this player received a valuable drop, otherwise null. */
	static BroadcastLoot lootFromBroadcast(String msg, String rsn)
	{
		Matcher m = LOOT_BROADCAST.matcher(msg.replace('\u00a0', ' ').trim());
		if (!m.matches() || !m.group(1).trim().equalsIgnoreCase(rsn))
		{
			return null;
		}
		int quantity = 1;
		if (m.group(2) != null)
		{
			try
			{
				quantity = Math.max(1, Integer.parseInt(m.group(2).replace(",", "")));
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}
		return new BroadcastLoot(m.group(3).trim(), quantity);
	}

	private String myName()
	{
		Player me = client.getLocalPlayer();
		return me == null || me.getName() == null ? "You" : DropSender.cleanName(me.getName());
	}

	/** Drop points: report a valuable item to the points server, which awards the points. False if not sent. */
	private boolean sendPoints(int id, String name, int quantity, String source, DropLine line)
	{
		long value = id > 0 ? (long) itemManager.getItemPrice(id) * quantity : 0;
		boolean fixed = PointsSender.isFixedItem(name);
		PointsSender.Link link = pointsLink();
		if (link == null || (!fixed && (value <= 0 || value < link.getMinValue())))
		{
			return false;
		}
		points.send(new PointsSender.Drop(client.getAccountHash(), myName(), id, name, quantity, value,
			source == null ? "" : source, fixed ? PointsSender.FIXED : PointsSender.ITEM, line));
		return true;
	}

	/** Drop points: report a pet. An empty name means the game did not say which one. False if not sent. */
	private boolean sendPet(String name, DropLine line)
	{
		if (pointsLink() == null)
		{
			return false;
		}
		points.send(new PointsSender.Drop(client.getAccountHash(), myName(), -1, name, 1, 0, "", PointsSender.PET,
			line != null ? line : new DropLine(myName(), name, 0, Collections.emptyList())));
		return true;
	}

	/** The logged-in account's points link, or null if drop points are off or it is not linked. */
	private PointsSender.Link pointsLink()
	{
		Player me = client.getLocalPlayer();
		return !config.points() || me == null || me.getName() == null ? null : points.link(client.getAccountHash());
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (event.getType() == ChatMessageType.CLAN_MESSAGE)
		{
			// The game's own broadcasts (never what members type), and only the one about this player.
			String text = Text.removeTags(event.getMessage());
			String pet = petFromBroadcast(text, myName());
			if (pet != null && !petJustHandled())
			{
				petNamed(pet);
			}
			BroadcastLoot loot = pet == null && lootTrackerOff() ? lootFromBroadcast(text, myName()) : null;
			if (loot != null)
			{
				pendingBroadcasts.add(loot);
			}
			return;
		}
		if (event.getType() != ChatMessageType.GAMEMESSAGE && event.getType() != ChatMessageType.SPAM)
		{
			return;
		}
		String msg = Text.removeTags(event.getMessage());

		if (isPetMessage(msg))
		{
			if (!petJustHandled())
			{
				petNameWait = PET_NAME_WAIT_TICKS;
			}
			return;
		}

		if (msg.startsWith(COLLECTION_LOG_PREFIX))
		{
			String item = msg.substring(COLLECTION_LOG_PREFIX.length()).trim();
			if (petNameWait >= 0)
			{
				petCandidates.add(item);
				petNameWait = Math.min(petNameWait, PET_BROADCAST_WAIT_TICKS);
			}
			else if (!petJustHandled() || !samePet(item, lastPet))
			{
				collectionLogItem(item, false);
			}
		}
	}

	private void collectionLogItem(String item, boolean pet)
	{
		// Its collection log line may have come before anything said it was a pet: already handled for the bingo.
		DropLine line = pet && recentCollog.containsKey(BingoBoard.norm(item)) ? null : flag(item, 1, pet, true, -1);
		if (pet && sendPet(item, line))
		{
			return; // its line is posted with the clan points
		}
		if (line != null && line.isBingo())
		{
			heldLines.put(BingoBoard.norm(item), line);
		}
	}

	/** The player's new pet is known. Collection log lines that were not the pet are handled as normal items. */
	private void petNamed(String name)
	{
		String pet = name;
		List<String> seen = new ArrayList<>(petCandidates);
		petDone();
		for (String item : seen)
		{
			if (samePet(item, name))
			{
				pet = item; // the collection log spelling is the one boards use
			}
			else
			{
				collectionLogItem(item, false);
			}
		}
		lastPet = pet;
		collectionLogItem(pet, true);
	}

	private void petDone()
	{
		petNameWait = -1;
		petCandidates.clear();
		lastPet = "";
		lastPetTick = tick;
	}

	private boolean petJustHandled()
	{
		return tick - lastPetTick <= SAME_PET_TICKS;
	}

	/** The pet's name if this clan broadcast says that this player got one, otherwise null. */
	static String petFromBroadcast(String msg, String rsn)
	{
		Matcher m = PET_BROADCAST.matcher(msg.replace('\u00a0', ' ').trim());
		return m.matches() && m.group(1).trim().equalsIgnoreCase(rsn) ? m.group(2).trim() : null;
	}

	/** "Pet smoke devil" and "Smoke devil" are the same pet. */
	static boolean samePet(String a, String b)
	{
		return petKey(a).equals(petKey(b));
	}

	private static String petKey(String name)
	{
		return name.toLowerCase(Locale.ENGLISH).replaceAll("['\u2019.]", "").trim().replaceFirst("^pet ", "");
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

		if (client.getGameState() == GameState.LOGGED_IN)
		{
			for (String line = pendingChat.poll(); line != null; line = pendingChat.poll())
			{
				announce(line, null);
			}
			for (String line = dropChat.poll(); line != null; line = dropChat.poll())
			{
				chatLine("The Syndicate: ", line);
			}
			for (String line = pointsChat.poll(); line != null; line = pointsChat.poll())
			{
				chatLine("Drop points: ", line);
			}
		}

		if (config.points())
		{
			points.retryDue();
			Player me = client.getLocalPlayer();
			String name = me == null ? null : DropSender.cleanName(me.getName());
			long accountHash = client.getAccountHash();
			if (name != null && !name.isEmpty() && accountHash != -1)
			{
				String code = config.pointsCode().trim();
				if (linkPending && !code.isEmpty())
				{
					linkPending = false;
					points.linkAccount(code, name, accountHash);
				}
				else if (code.isEmpty() && points.link(accountHash) == null && pointsReminded.add(accountHash))
				{
					chatLine("Drop points: ", name + " is not linked yet. Get a link code from the clan Discord"
						+ " and paste it into this plugin's 'Link code' setting.");
				}
			}
		}

		if (config.connect())
		{
			sender.retryDue();
			Player me = client.getLocalPlayer();
			String name = me == null ? null : DropSender.cleanName(me.getName());
			if (name != null && !name.isEmpty() && !name.equals(registeredRsn))
			{
				registeredRsn = name;
				sender.register(name);
				lastProgressMs = 0; // check team progress straight away
			}
			BingoBoard b = activeBoard();
			long nowMs = System.currentTimeMillis();
			if (registeredRsn != null && b != null && nowMs - lastChangedCheckMs > CHANGED_MS)
			{
				// Teammates' drops: refresh the board soon after anything changes.
				lastChangedCheckMs = nowMs;
				sender.fetchChanged(stamp ->
				{
					String before = lastChangedStamp;
					lastChangedStamp = stamp;
					if (before != null && !before.equals(stamp))
					{
						lastProgressMs = 0;
					}
				});
			}
			if (registeredRsn != null && b != null && b.getSlug() != null
				&& System.currentTimeMillis() - lastProgressMs > PROGRESS_MS)
			{
				lastProgressMs = System.currentTimeMillis();
				sender.fetchProgress(registeredRsn, b.getSlug());
			}
		}

		if (config.connect() && !fetching)
		{
			// Re-read now and then so board changes and the codeword arrive without
			// a restart; sooner while waiting for the codeword or after a failure.
			BingoBoard b = board;
			boolean waiting = status == Status.FAILED || status == Status.CONNECTING
				|| (b != null && b.isRunning(Instant.now()) && (b.getCodeword() == null || b.getCodeword().isEmpty()));
			if (System.currentTimeMillis() - lastFetchMs > (waiting ? RETRY_MS : REFRESH_MS))
			{
				fetchBoard();
			}
		}

		if (petNameWait > 0)
		{
			petNameWait--;
		}
		else if (petNameWait == 0)
		{
			BingoBoard b = activeBoard();
			if (!petCandidates.isEmpty())
			{
				petNamed(petCandidates.get(0)); // no clan broadcast: the collection log line names it
				b = null;
			}
			else
			{
				// Nothing named it (not in the clan chat, and no collection log line).
				petDone();
				sendPet("", null);
			}
			if (b != null)
			{
				b.getTiles().stream().filter(BingoBoard.Tile::isAnyPet).findFirst().ifPresent(t ->
					announce("Pet received, but its name is unknown. Turn on the game's collection log"
						+ " notification so pets are named. Tile " + t.getId() + " may count: screenshot it.", "Pet"));
			}
		}

		for (Iterator<BroadcastLoot> it = pendingBroadcasts.iterator(); it.hasNext(); )
		{
			BroadcastLoot loot = it.next();
			if (--loot.wait <= 0)
			{
				it.remove();
				broadcastLoot(loot);
			}
		}

		if (screenshotIn > 0)
		{
			screenshotIn--;
		}
		else if (screenshotIn == 0)
		{
			screenshotIn = -1;
			List<DropSender.Drop> drops = new ArrayList<>(awaitingShot);
			awaitingShot.clear();
			takeScreenshot(screenshotName, drops);
		}

		// No loot came with this collection log slot (pets, some chests): post its line alone.
		heldLines.entrySet().removeIf(e ->
		{
			if (tick - recentCollog.getOrDefault(e.getKey(), 0) < HELD_LINE_TICKS)
			{
				return false;
			}
			dropChat.add(e.getValue().text(0));
			return true;
		});

		for (Map<String, Integer> recent : List.of(recentLoot, recentCollog, recentAnyLoot))
		{
			for (Iterator<Map.Entry<String, Integer>> it = recent.entrySet().iterator(); it.hasNext(); )
			{
				if (tick - it.next().getValue() > SAME_DROP_TICKS)
				{
					it.remove();
				}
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
		if (!b.isRunning(Instant.now()))
		{
			return null;
		}
		return b;
	}

	/**
	 * Tiles teammates finished between two updates. Empty when there is nothing fair to compare
	 * with: the first update after logging in, another event, or the player's team changed.
	 */
	static List<DropSender.TeamTile> newTeamTiles(DropSender.Progress before, DropSender.Progress now, Set<Integer> mine)
	{
		if (before == null || before.getTiles() == null || now.getTiles() == null
			|| now.getSlug() == null || !now.getSlug().equals(before.getSlug())
			|| now.getTeam() == null || !now.getTeam().equals(before.getTeam()))
		{
			return Collections.emptyList();
		}
		List<DropSender.TeamTile> fresh = new ArrayList<>();
		for (DropSender.TeamTile t : now.getTiles())
		{
			if (t.isDone() && !before.getDone().contains(t.getId()) && !mine.contains(t.getId()) && !t.getDrops().isEmpty())
			{
				fresh.add(t);
			}
		}
		return fresh;
	}

	private void progressReceived(DropSender.Progress p)
	{
		// A reply that lands after logging out updates the board but never pops up.
		boolean online = registeredRsn != null;
		Set<Integer> mine = p.getSlug() != null && p.getSlug().equals(doneSlug) ? doneTiles : Collections.emptySet();
		if (online)
		{
			for (DropSender.TeamTile t : newTeamTiles(popupBaseline, p, mine))
			{
				String who = t.getDrops().get(t.getDrops().size() - 1).getRsn();
				popup(BingoPopupOverlay.Kind.TEAMMATE, who + " completed a tile", t.getName(), t.getId(),
					t.getIcon() > 0 ? itemManager.getImage(t.getIcon()) : null, 0, 0, t.getPoints());
			}
		}
		popupBaseline = online ? p : null;
		teamProgress = p;
		synchronized (localAdded)
		{
			localAdded.clear();
		}
		doneSlug = p.getSlug();
		doneTiles = new HashSet<>(p.getDone());
		SwingUtilities.invokeLater(() -> panel.update(p));
	}

	private void popup(BingoPopupOverlay.Kind kind, String headline, String text, int tileId,
		java.awt.image.BufferedImage icon, int count, int needed, int points)
	{
		if (config.popups())
		{
			popups.show(new BingoPopupOverlay.Popup(kind, headline, text, tileId, icon, count, needed, points));
		}
	}

	/** Team progress of a set tile: last known from the site plus what this client added since. */
	private int teamCount(BingoBoard.Tile t)
	{
		int known = 0;
		DropSender.Progress p = teamProgress;
		if (p != null && p.getTiles() != null)
		{
			for (DropSender.TeamTile x : p.getTiles())
			{
				if (x.getId() == t.getId())
				{
					known = x.getProgress();
				}
			}
		}
		synchronized (localAdded)
		{
			return known + localAdded.getOrDefault(t.getId(), 0);
		}
	}

	private boolean tileDone(BingoBoard b, BingoBoard.Tile t)
	{
		return b.getSlug() != null && b.getSlug().equals(doneSlug) && doneTiles.contains(t.getId());
	}

	/** Remember a one-drop tile as done right away, before the site confirms it. */
	private void markDone(BingoBoard b, BingoBoard.Tile t)
	{
		if (b.getSlug() == null)
		{
			return;
		}
		Set<Integer> next = new HashSet<>(b.getSlug().equals(doneSlug) ? doneTiles : Collections.emptySet());
		next.add(t.getId());
		doneSlug = b.getSlug();
		doneTiles = next;
	}

	/**
	 * Handles one drop for the bingo: popups, screenshot and sending it to the site. Returns its
	 * chat line, or null if it does not count for an open tile. With chat lines turned off the
	 * line has no bingo part.
	 */
	private DropLine flag(String itemName, int quantity, boolean isPet, boolean fromCollectionLog, int itemId)
	{
		BingoBoard b = activeBoard();
		List<BingoBoard.Tile> open = new ArrayList<>();
		if (b != null)
		{
			for (BingoBoard.Tile t : b.matches(itemName, isPet))
			{
				// The team already has this tile: stay quiet, no screenshot, nothing sent.
				if (tileDone(b, t))
				{
					continue;
				}
				open.add(t);
			}
		}
		if (open.isEmpty())
		{
			// The collection log line may already have claimed this drop's tile.
			return fromCollectionLog ? null : heldLines.remove(BingoBoard.norm(itemName));
		}
		// A new collection log slot comes with the loot itself: one drop seen two
		// ways. Pair them up (whichever comes first wins), but never merge two
		// separate kills that drop the same item.
		String key = BingoBoard.norm(itemName);
		Map<String, Integer> same = fromCollectionLog ? recentCollog : recentLoot;
		Map<String, Integer> other = fromCollectionLog ? recentLoot : recentCollog;
		if (other.remove(key) != null)
		{
			return heldLines.remove(key);
		}
		same.put(key, tick);

		scheduleScreenshot(itemName);
		int bingoPoints = 0;
		List<String> progress = new ArrayList<>();

		java.awt.image.BufferedImage icon = itemId > 0 ? itemManager.getImage(itemId, quantity, quantity > 1) : null;
		for (BingoBoard.Tile t : open)
		{
			// Collection log lines have no item id; fall back to the tile's own icon.
			java.awt.image.BufferedImage tileIcon = icon != null ? icon
				: t.getIcon() > 0 ? itemManager.getImage(t.getIcon()) : null;
			if (t.getNeeded() <= 1)
			{
				popup(BingoPopupOverlay.Kind.COMPLETE, "Tile complete!", t.getName(), t.getId(), tileIcon, 0, 0, t.getPoints());
				bingoPoints += t.getPoints();
				continue;
			}
			int count;
			synchronized (localAdded)
			{
				localAdded.merge(t.getId(), quantity, Integer::sum);
			}
			count = teamCount(t);
			if (count >= t.getNeeded())
			{
				popup(BingoPopupOverlay.Kind.COMPLETE, "Tile complete!", t.getName(), t.getId(), tileIcon, 0, 0, t.getPoints());
				bingoPoints += t.getPoints();
				markDone(b, t);
			}
			else
			{
				popup(BingoPopupOverlay.Kind.PROGRESS, "Tile progress", t.getName(), t.getId(), tileIcon, count, t.getNeeded(), t.getPoints());
				progress.add(count + "/" + t.getNeeded() + " towards " + t.getName());
			}
		}

		Player me = client.getLocalPlayer();
		if (config.connect() && me != null && me.getName() != null)
		{
			DropSender.Drop drop = new DropSender.Drop(DropSender.cleanName(me.getName()), itemName, quantity,
				isPet ? "pet" : "drop");
			drop.setSlug(b.getSlug());
			for (BingoBoard.Tile t : open)
			{
				if (t.getNeeded() <= 1)
				{
					markDone(b, t);
				}
			}
			if (config.screenshots() && screenshotIn >= 0)
			{
				awaitingShot.add(drop); // sent with the screenshot
			}
			else
			{
				sender.send(drop);
			}
		}
		return config.dropMessages()
			? new DropLine(myName(), DropLine.item(itemName, quantity), bingoPoints, progress)
			: new DropLine(myName(), DropLine.item(itemName, quantity), 0, Collections.emptyList());
	}

	/** Schedules a screenshot for this drop unless one is already pending. */
	private void scheduleScreenshot(String label)
	{
		if (config.screenshots() && screenshotIn < 0)
		{
			screenshotName = "Bingo " + label.replaceAll("[^A-Za-z0-9 '()-]", "") + " " + FILE_TIME.format(Instant.now());
			screenshotIn = SCREENSHOT_DELAY_TICKS;
		}
	}

	/** Posts a chat line; with a screenshot label, also schedules a screenshot. */
	private void announce(String text, String screenshotLabel)
	{
		chatLine("Syndicate Bingo: ", text);

		if (screenshotLabel != null && config.screenshots() && screenshotIn < 0)
		{
			screenshotName = "Bingo " + screenshotLabel.replaceAll("[^A-Za-z0-9 '()-]", "") + " " + FILE_TIME.format(Instant.now());
			screenshotIn = SCREENSHOT_DELAY_TICKS;
		}
	}

	private void chatLine(String label, String text)
	{
		String message = new ChatMessageBuilder()
			.append(ChatColorType.HIGHLIGHT)
			.append(label)
			.append(ChatColorType.NORMAL)
			.append(text)
			.build();
		chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatMessageType.GAMEMESSAGE)
			.runeLiteFormattedMessage(message)
			.build());
	}

	private void takeScreenshot(String fileName, List<DropSender.Drop> drops)
	{
		drawManager.requestNextFrameListener(image ->
			executor.execute(() ->
			{
				BufferedImage shot = ImageUtil.bufferedImageFromImage(image);
				imageCapture.saveScreenshot(shot, fileName, "Syndicate Bingo", true, false);
				if (drops.isEmpty())
				{
					return;
				}
				String jpeg = null;
				try
				{
					jpeg = DropSender.toJpegBase64(shot);
				}
				catch (IOException e)
				{
					log.debug("Could not encode bingo screenshot", e);
				}
				for (DropSender.Drop d : drops)
				{
					d.setShot(jpeg);
					sender.send(d);
				}
			}));
	}

	@Provides
	SyndicateBingoConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(SyndicateBingoConfig.class);
	}
}
