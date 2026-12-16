package com.syndicatebingo;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Clan drop points: reports the player's own drops to the clan points server.
 *
 * Each OSRS account is linked once with a one-time code from the clan. The server
 * answers with a private key for that account only; after that every drop is
 * signed with it (HMAC-SHA256 over the timestamp and body), so nobody can send
 * drops in someone else's name, and a leaked key affects one account, not the clan.
 * The key itself is never sent again. The server prices the items and decides
 * the points; this only reports what the player received.
 */
@Slf4j
@Singleton
class PointsSender
{
	/** The clan site, which checks drops and passes them to the bot. For testing: ./gradlew run -PpointsApi=http://localhost:8787 */
	static final String API = System.getProperty("syndicate.pointsApi", "https://osrsthesyndicate.netlify.app").replaceAll("/+$", "");
	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
	private static final String LINK_PREFIX = "pointsLink_";
	private static final int MAX_ATTEMPTS = 6;
	private static final long RETRY_MS = 30_000L;

	/** What the server gave this account when it was linked. Kept in the RuneLite config, never shown. */
	@Data
	static class Link
	{
		String linkId;
		String key;
		String rsn;
		/** Drops worth less than this (GE value, gp) are not sent. Set by the server. */
		long minValue;
	}

	/** An item priced by its market value. */
	static final String ITEM = "item";
	/** An untradeable (dusts, mutagens...) the clan gives set points for. */
	static final String FIXED = "fixed";
	/** A pet; the item is its name, or empty if the game did not say which one. */
	static final String PET = "pet";

	private static final Set<String> FIXED_ITEMS = Set.of("metamorphic dust", "twisted ancestral colour kit",
		"sanguine dust", "sanguine ornament kit", "holy ornament kit", "tanzanite mutagen", "magma mutagen",
		"parasitic egg", "araxyte fang");

	/** Items sent whatever their market value, because the clan gives them set points. */
	static boolean isFixedItem(String name)
	{
		String n = name.toLowerCase(Locale.ENGLISH);
		return FIXED_ITEMS.contains(n) || n.endsWith(" champion scroll");
	}

	@Data
	static class Drop
	{
		final String id = UUID.randomUUID().toString();
		final long accountHash;
		final String rsn;
		final int itemId;
		final String item;
		final int qty;
		/** GE value the client sees; the server uses its own price and only falls back to this. */
		final long value;
		final String source;
		final String kind;
		final String at = Instant.now().toString();
		/** This drop's chat line, posted once with the points when the server answers. */
		final DropLine line;
		boolean lineShown;
		int attempts;
		long nextAttemptMs;

		/** What to call it in chat. */
		String label()
		{
			return item.isEmpty() ? "Your pet" : item;
		}
	}

	@Data
	private static class Reply
	{
		String error;
		String linkId;
		String key;
		String rsn;
		Long minValue;
		String item;
		Integer points;
		Boolean held;
		String note;
	}

	private final OkHttpClient okHttpClient;
	private final Gson gson;
	private final ConfigManager configManager;
	private final Queue<Drop> retries = new ConcurrentLinkedQueue<>();
	private Consumer<String> chat = s -> { };
	/** Where finished drop lines go. */
	private Consumer<String> dropChat = s -> { };

	@Inject
	PointsSender(OkHttpClient okHttpClient, Gson gson, ConfigManager configManager)
	{
		this.okHttpClient = okHttpClient;
		this.gson = gson;
		this.configManager = configManager;
	}

	void setChat(Consumer<String> chat)
	{
		this.chat = chat;
	}

	void setDropChat(Consumer<String> dropChat)
	{
		this.dropChat = dropChat;
	}

	/**
	 * Posts the drop's line with the clan points it earned. Without points there is only a line
	 * if it counted for the bingo, and the bingo part is never repeated after a retry.
	 */
	private void say(Drop drop, int clanPoints)
	{
		DropLine l = drop.lineShown
			? new DropLine(drop.line.getRsn(), drop.line.getItem(), 0, Collections.emptyList()) : drop.line;
		if (clanPoints > 0 || l.isBingo())
		{
			dropChat.accept(l.text(clanPoints));
		}
		drop.lineShown = true;
	}

	void clear()
	{
		retries.clear();
	}

	/** The link for this OSRS account, or null if it is not linked yet. */
	Link link(long accountHash)
	{
		if (accountHash == -1)
		{
			return null;
		}
		String json = configManager.getConfiguration(SyndicateBingoConfig.GROUP, LINK_PREFIX + accountHash);
		if (json == null || json.isEmpty())
		{
			return null;
		}
		try
		{
			Link l = gson.fromJson(json, Link.class);
			return l == null || l.key == null || l.linkId == null ? null : l;
		}
		catch (Exception e)
		{
			return null;
		}
	}

	void unlink(long accountHash)
	{
		configManager.unsetConfiguration(SyndicateBingoConfig.GROUP, LINK_PREFIX + accountHash);
	}

	/** Swaps a one-time code for this account's own key. */
	void linkAccount(String code, String rsn, long accountHash)
	{
		Map<String, Object> body = new HashMap<>();
		body.put("code", code.trim());
		body.put("rsn", rsn);
		body.put("accountHash", String.valueOf(accountHash));
		Request request = new Request.Builder()
			.url(API + "/api/points/link")
			.post(RequestBody.create(JSON, gson.toJson(body)))
			.build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Points link failed", e);
				chat.accept("Could not reach the points server to link " + rsn + ". Try the code again later.");
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					Reply reply = read(r);
					if (!r.isSuccessful() || reply.key == null || reply.linkId == null)
					{
						chat.accept("Link failed: " + (reply.error == null ? "error " + r.code() : reply.error));
						return;
					}
					Link l = new Link();
					l.linkId = reply.linkId;
					l.key = reply.key;
					l.rsn = reply.rsn == null ? rsn : reply.rsn;
					l.minValue = reply.minValue == null ? 0 : reply.minValue;
					configManager.setConfiguration(SyndicateBingoConfig.GROUP, LINK_PREFIX + accountHash, gson.toJson(l));
					configManager.setConfiguration(SyndicateBingoConfig.GROUP, "pointsCode", "");
					chat.accept(l.rsn + " is linked. Your drops now earn clan points from this computer.");
				}
			}
		});
	}

	/** Sends a drop, signed with the account's key. Retries on network trouble. */
	void send(Drop drop)
	{
		Link l = link(drop.accountHash);
		if (l == null)
		{
			say(drop, 0);
			return;
		}
		drop.attempts++;
		Map<String, Object> body = new HashMap<>();
		body.put("id", drop.id);
		body.put("rsn", drop.rsn);
		body.put("accountHash", String.valueOf(drop.accountHash));
		body.put("itemId", drop.itemId);
		body.put("item", drop.item);
		body.put("qty", drop.qty);
		body.put("value", drop.value);
		body.put("source", drop.source);
		body.put("kind", drop.kind);
		body.put("at", drop.at);
		String json = gson.toJson(body);
		String ts = String.valueOf(System.currentTimeMillis());
		String sig;
		try
		{
			sig = sign(l.key, ts, json);
		}
		catch (GeneralSecurityException e)
		{
			log.debug("Could not sign drop", e);
			say(drop, 0);
			return;
		}
		Request request = new Request.Builder()
			.url(API + "/api/points/drop")
			.header("x-link", l.linkId)
			.header("x-ts", ts)
			.header("x-sig", sig)
			.post(RequestBody.create(JSON, json))
			.build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Points drop send failed", e);
				retryLater(drop);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					Reply reply = read(r);
					if (r.isSuccessful())
					{
						if (Boolean.TRUE.equals(reply.held))
						{
							say(drop, 0);
							chat.accept(drop.label() + " is waiting for a mod to check it" + (reply.note == null ? "." : ": " + reply.note));
						}
						else
						{
							say(drop, reply.points == null ? 0 : reply.points);
						}
						return;
					}
					if (r.code() == 429 || r.code() >= 500)
					{
						retryLater(drop);
						return;
					}
					say(drop, 0);
					if (r.code() == 401)
					{
						// The server no longer knows this key (unlinked by a mod, or reset).
						unlink(drop.accountHash);
						chat.accept("This account is no longer linked for drop points. Get a new link code to link it again.");
						return;
					}
					chat.accept(drop.label() + " was not counted: " + (reply.error == null ? "error " + r.code() : reply.error));
				}
			}
		});
	}

	private void retryLater(Drop drop)
	{
		say(drop, 0); // don't hold the bingo part back while the server is away
		if (drop.attempts >= MAX_ATTEMPTS)
		{
			chat.accept(drop.label() + " could not be sent to the points server. Tell a mod if it should count.");
			return;
		}
		if (drop.attempts == 1)
		{
			chat.accept("Could not reach the points server. " + drop.label() + " will be sent when it is back.");
		}
		drop.nextAttemptMs = System.currentTimeMillis() + RETRY_MS;
		retries.add(drop);
	}

	/** Called every game tick: resend drops whose wait is over. */
	void retryDue()
	{
		long now = System.currentTimeMillis();
		for (int i = retries.size(); i > 0; i--)
		{
			Drop d = retries.poll();
			if (d == null)
			{
				return;
			}
			if (d.nextAttemptMs <= now)
			{
				send(d);
			}
			else
			{
				retries.add(d);
			}
		}
	}

	/** Hex HMAC-SHA256 of "timestamp.body" with the account's key. */
	static String sign(String key, String ts, String body) throws GeneralSecurityException
	{
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		byte[] out = mac.doFinal((ts + "." + body).getBytes(StandardCharsets.UTF_8));
		StringBuilder sb = new StringBuilder();
		for (byte b : out)
		{
			sb.append(String.format("%02x", b));
		}
		return sb.toString();
	}

	private Reply read(Response r)
	{
		try
		{
			Reply x = r.body() == null ? null : gson.fromJson(r.body().charStream(), Reply.class);
			return x == null ? new Reply() : x;
		}
		catch (Exception e)
		{
			return new Reply();
		}
	}
}
