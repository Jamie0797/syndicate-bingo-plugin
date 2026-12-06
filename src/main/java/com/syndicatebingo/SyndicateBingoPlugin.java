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
	name = "Syndicate Bingo",
	description = "Syndicate clan bingo: flags drops that count for a tile, screenshots them and shows the event codeword",
	tags = {"bingo", "clan", "event", "syndicate", "screenshot"}
)
public class SyndicateBingoPlugin extends Plugin
{
	/** The event the practice board setting points at (a test event on the site). */
	static final String PRACTICE_EVENT = "test-lab";

	private static final String COLLECTION_LOG_PREFIX = "New item added to your collection log:";
	/** Ticks to wait before the screenshot, so the drop and the chat line are both on screen. */
	private static final int SCREENSHOT_DELAY_TICKS = 2;
	/** A pet message is followed by its collection log line within a few ticks, which names the pet. */
	private static final int PET_NAME_WAIT_TICKS = 8;
	/** The same item seen as loot and as a new collection log slot is one drop. */
	private static final int SAME_DROP_TICKS = 10;
	/** How often the board is re-read while connected (it is small and cached by the site). */
	private static final long REFRESH_MS = 10 * 60 * 1000L;
	/** Faster re-read while waiting for something: a failed download, or the codeword at the start. */
	private static final long RETRY_MS = 60 * 1000L;
	static final DateTimeFormatter START_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC);
	private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(ZoneOffset.UTC);

	enum Status
	{
		/** "Connect to Syndicate Bingo" is off. */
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

	private BingoPanel panel;
	private NavigationButton navButton;
	/** Latest team progress from the site (own team only). */
	private volatile DropSender.Progress teamProgress;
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
	private String registeredRsn;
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

	/** Recently flagged loot (normalised name -> tick), to pair it with its collection log line. */
	private final Map<String, Integer> recentLoot = new HashMap<>();
	/** Recently flagged collection log lines (normalised name -> tick). */
	private final Map<String, Integer> recentCollog = new HashMap<>();
	private int tick;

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
		linkPending = !config.pointsCode().trim().isEmpty();
		overlayManager.add(overlay);
		overlayManager.add(popups);
		panel = new BingoPanel(this::refreshProgress, itemManager::getImage);
		navButton = NavigationButton.builder()
			.tooltip("Syndicate Bingo")
			.icon(icon())
			.priority(8)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
		sender.setChat(pendingChat::add);
		sender.setSavedListener(d ->
		{
			if (config.chatLines())
			{
				pendingChat.add(d.getItem() + " saved on the bingo site.");
			}
		});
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
		popups.clear();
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
		recentLoot.clear();
		recentCollog.clear();
		points.clear();
		pointsChat.clear();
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
			SwingUtilities.invokeLater(() -> panel.showMessage(
				"Turn on 'Connect to Syndicate Bingo' in the plugin settings to see your team's board."));
		}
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
		String url = DropSender.SITE + "/api/board" + (config.practiceBoard() ? "?slug=" + PRACTICE_EVENT : "");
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

	/** The codeword to show: the site's during the event, else the player's own override. */
	String codeword()
	{
		BingoBoard b = board;
		if (b != null && b.getCodeword() != null && !b.getCodeword().trim().isEmpty())
		{
			return b.getCodeword().trim();
		}
		return config.codeword().trim();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGIN_SCREEN)
		{
			registeredRsn = null; // may log in on another account
		}
		if (event.getGameState() == GameState.LOGGED_IN && !config.connect() && !remindedToConnect)
		{
			remindedToConnect = true;
			pendingChat.add("Not connected. To take part, turn on 'Connect to Syndicate Bingo' in this plugin's settings.");
		}
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event)
	{
		handleLoot(event.getItems());
		pointsLoot(event.getItems(), event.getNpc().getName());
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
		pointsLoot(event.getItems(), event.getName());
	}

	/** Drop points: report each valuable item to the points server, which awards the points. */
	private void pointsLoot(Collection<ItemStack> items, String source)
	{
		if (!config.points())
		{
			return;
		}
		Player me = client.getLocalPlayer();
		long accountHash = client.getAccountHash();
		PointsSender.Link link = points.link(accountHash);
		if (me == null || me.getName() == null || link == null)
		{
			return;
		}
		for (ItemStack stack : items)
		{
			int id = itemManager.canonicalize(stack.getId());
			long value = (long) itemManager.getItemPrice(id) * stack.getQuantity();
			if (value <= 0 || value < link.getMinValue())
			{
				continue;
			}
			String name = itemManager.getItemComposition(id).getName();
			points.send(new PointsSender.Drop(accountHash, DropSender.cleanName(me.getName()), id, name,
				stack.getQuantity(), value, source == null ? "" : source));
		}
	}

	private void handleLoot(Collection<ItemStack> items)
	{
		for (ItemStack stack : items)
		{
			int id = itemManager.canonicalize(stack.getId());
			String name = itemManager.getItemComposition(id).getName();
			flag(name, stack.getQuantity(), false, false, id);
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
			flag(item, 1, pet, true, -1);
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

		if (client.getGameState() == GameState.LOGGED_IN)
		{
			for (String line = pendingChat.poll(); line != null; line = pendingChat.poll())
			{
				announce(line, null);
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
			List<DropSender.Drop> drops = new ArrayList<>(awaitingShot);
			awaitingShot.clear();
			takeScreenshot(screenshotName, drops);
		}

		for (Map<String, Integer> recent : List.of(recentLoot, recentCollog))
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
		if (config.onlyDuringEvent() && !b.isRunning(Instant.now()))
		{
			return null;
		}
		return b;
	}

	private void progressReceived(DropSender.Progress p)
	{
		DropSender.Progress previous = teamProgress;
		// Teammates' completions since the last check (not on the first load).
		if (previous != null && previous.getTiles() != null && p.getTiles() != null
			&& p.getSlug() != null && p.getSlug().equals(previous.getSlug()))
		{
			Set<Integer> before = new HashSet<>(previous.getDone());
			Set<Integer> mine = p.getSlug().equals(doneSlug) ? doneTiles : Collections.emptySet();
			for (DropSender.TeamTile t : p.getTiles())
			{
				if (t.isDone() && !before.contains(t.getId()) && !mine.contains(t.getId()) && !t.getDrops().isEmpty())
				{
					String who = t.getDrops().get(t.getDrops().size() - 1).getRsn();
					popup(BingoPopupOverlay.Kind.TEAMMATE, who + " completed a tile", t.getName(), t.getId(),
						t.getIcon() > 0 ? itemManager.getImage(t.getIcon()) : null, 0, 0, t.getPoints());
				}
			}
		}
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

	static boolean isTestItem(String testItem, String itemName)
	{
		String want = BingoBoard.norm(testItem);
		return !want.isEmpty() && want.equals(BingoBoard.norm(itemName));
	}

	private void flag(String itemName, int quantity, boolean isPet, boolean fromCollectionLog, int itemId)
	{
		List<String> labels = new ArrayList<>();
		if (isTestItem(config.testItem(), itemName))
		{
			labels.add("the TEST tile (Test item setting)");
		}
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
				labels.add("tile " + t.getId() + " " + t.getName() + (t.getNeeded() > 1 ? " (counts towards " + t.getNeeded() + ")" : ""));
			}
		}
		boolean onBoard = !open.isEmpty();
		if (labels.isEmpty())
		{
			return;
		}
		// A new collection log slot comes with the loot itself: one drop seen two
		// ways. Pair them up (whichever comes first wins), but never merge two
		// separate kills that drop the same item.
		String key = BingoBoard.norm(itemName);
		Map<String, Integer> same = fromCollectionLog ? recentCollog : recentLoot;
		Map<String, Integer> other = fromCollectionLog ? recentLoot : recentCollog;
		if (other.remove(key) != null)
		{
			return;
		}
		same.put(key, tick);

		String item = (quantity > 1 ? quantity + " x " : "") + itemName;
		if (config.chatLines())
		{
			announce(item + " counts for " + String.join(" and ", labels) + "."
				+ (config.screenshots() ? " Screenshot taken." : ""), itemName);
		}
		else
		{
			scheduleScreenshot(itemName);
		}

		java.awt.image.BufferedImage icon = itemId > 0 ? itemManager.getImage(itemId, quantity, quantity > 1) : null;
		if (open.isEmpty())
		{
			popup(BingoPopupOverlay.Kind.TEST, "Test item matched", item + " counts for the TEST tile", 0, icon, 0, 0, 0);
		}
		for (BingoBoard.Tile t : open)
		{
			// Collection log lines have no item id; fall back to the tile's own icon.
			java.awt.image.BufferedImage tileIcon = icon != null ? icon
				: t.getIcon() > 0 ? itemManager.getImage(t.getIcon()) : null;
			if (t.getNeeded() <= 1)
			{
				popup(BingoPopupOverlay.Kind.COMPLETE, "Tile complete!", t.getName(), t.getId(), tileIcon, 0, 0, t.getPoints());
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
				markDone(b, t);
			}
			else
			{
				popup(BingoPopupOverlay.Kind.PROGRESS, "Tile progress", t.getName(), t.getId(), tileIcon, count, t.getNeeded(), t.getPoints());
			}
		}

		// Real board drops go to the site (the test item never does).
		Player me = client.getLocalPlayer();
		if (onBoard && config.connect() && me != null && me.getName() != null)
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
