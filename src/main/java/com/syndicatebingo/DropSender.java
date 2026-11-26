package com.syndicatebingo;

import com.google.gson.Gson;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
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
 * Talks to the Syndicate Bingo site: links the RSN to this install and sends
 * tile drops with their screenshot. The site decides what counts; this only
 * reports what the player received.
 */
@Slf4j
@Singleton
class DropSender
{
	static final String SITE = "https://syndicate-bingo.netlify.app";
	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
	private static final int MAX_WIDTH = 1280;
	private static final int MAX_BYTES = 1_400_000;
	private static final int MAX_ATTEMPTS = 6;
	private static final long RETRY_MS = 30_000L;

	@Data
	static class Drop
	{
		final String key = UUID.randomUUID().toString();
		final String rsn;
		final String item;
		final int qty;
		final String kind;
		final String clientAt = Instant.now().toString();
		/** The event this drop was flagged for; the reply says what that team has done. */
		String slug;
		String shot;
		int attempts;
		long nextAttemptMs;
	}

	/** The player's own team in one event (from the site). Never other teams. */
	@Data
	static class Progress
	{
		String slug;
		String team;
		List<Integer> done;
		List<String> members;
		int score;
		int maxScore;
		List<TeamTile> tiles;
	}

	@Data
	static class TeamTile
	{
		int id;
		/** Item id drawn for the tile; 0 = none. */
		int icon;
		String name;
		int points;
		int needed;
		int progress;
		boolean done;
		List<String> counts;
		List<TeamDrop> drops;
	}

	@Data
	static class TeamDrop
	{
		String rsn;
		String item;
		int qty;
		String at;
	}

	@Data
	private static class DropReply
	{
		String error;
		Progress progress;
	}

	private final OkHttpClient okHttpClient;
	private final Gson gson;
	private final ConfigManager configManager;
	private final Queue<Drop> retries = new ConcurrentLinkedQueue<>();

	/** Where chat lines go (the plugin posts them on the client thread). */
	private Consumer<String> chat = s -> { };
	/** Told when a drop is saved (the plugin decides whether to say so in chat). */
	private Consumer<Drop> saved = d -> { };
	/** Where team progress goes when the site reports it. */
	private Consumer<Progress> progress = p -> { };

	@Inject
	DropSender(OkHttpClient okHttpClient, Gson gson, ConfigManager configManager)
	{
		this.okHttpClient = okHttpClient;
		this.gson = gson;
		this.configManager = configManager;
	}

	void setChat(Consumer<String> chat)
	{
		this.chat = chat;
	}

	void setSavedListener(Consumer<Drop> saved)
	{
		this.saved = saved;
	}

	void setProgressListener(Consumer<Progress> progress)
	{
		this.progress = progress;
	}

	/** Asks the site (via its CDN cache) when team progress last changed. */
	void fetchChanged(Consumer<String> onStamp)
	{
		Request request = new Request.Builder().url(SITE + "/api/plugin/changed").get().build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Bingo change check failed", e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					Object at = r.isSuccessful() ? parse(r).get("at") : null;
					if (at != null)
					{
						onStamp.accept(at.toString());
					}
				}
			}
		});
	}

	/** Asks the site which tiles this player's team has already completed. */
	void fetchProgress(String rsn, String slug)
	{
		Request request = new Request.Builder()
			.url(SITE + "/api/plugin/progress?slug=" + slug)
			.header("x-rsn", cleanName(rsn))
			.header("x-key", installKey())
			.get()
			.build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Bingo progress check failed", e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					if (r.isSuccessful() && r.body() != null)
					{
						Progress p = gson.fromJson(r.body().charStream(), Progress.class);
						if (p != null && p.done != null)
						{
							progress.accept(p);
						}
					}
				}
				catch (Exception e)
				{
					log.debug("Bingo progress could not be read", e);
				}
			}
		});
	}

	void clear()
	{
		retries.clear();
	}

	/** The install's secret, made once and kept in the RuneLite config. */
	String installKey()
	{
		String k = configManager.getConfiguration(SyndicateBingoConfig.GROUP, "installKey");
		if (k == null || !k.matches("[a-f0-9]{64}"))
		{
			byte[] b = new byte[32];
			new SecureRandom().nextBytes(b);
			StringBuilder sb = new StringBuilder();
			for (byte x : b)
			{
				sb.append(String.format("%02x", x));
			}
			k = sb.toString();
			configManager.setConfiguration(SyndicateBingoConfig.GROUP, "installKey", k);
		}
		return k;
	}

	static String cleanName(String rsn)
	{
		return rsn == null ? "" : rsn.replace(' ', ' ').trim();
	}

	/** Claims (first time) or confirms this RSN for this install. */
	void register(String rsn)
	{
		Request request = new Request.Builder()
			.url(SITE + "/api/plugin/register")
			.header("x-rsn", cleanName(rsn))
			.header("x-key", installKey())
			.post(RequestBody.create(JSON, "{}"))
			.build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Bingo register failed", e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					Map<?, ?> body = parse(r);
					if (r.code() == 403)
					{
						chat.accept(String.valueOf(body.get("error")));
					}
					else if (r.isSuccessful() && Boolean.TRUE.equals(body.get("created")))
					{
						chat.accept(cleanName(rsn) + " is now linked to this computer. Your tile drops will be sent to the bingo site.");
					}
				}
			}
		});
	}

	/** Sends a drop (with its screenshot if it has one). Retries on network trouble. */
	void send(Drop drop)
	{
		drop.attempts++;
		Map<String, Object> body = new HashMap<>();
		body.put("key", drop.key);
		body.put("item", drop.item);
		body.put("qty", drop.qty);
		body.put("kind", drop.kind);
		body.put("clientAt", drop.clientAt);
		if (drop.slug != null)
		{
			body.put("slug", drop.slug);
		}
		if (drop.shot != null)
		{
			body.put("shot", drop.shot);
		}
		Request request = new Request.Builder()
			.url(SITE + "/api/plugin/drop")
			.header("x-rsn", drop.rsn)
			.header("x-key", installKey())
			.post(RequestBody.create(JSON, gson.toJson(body)))
			.build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Bingo drop send failed", e);
				retryLater(drop);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					if (r.isSuccessful())
					{
						saved.accept(drop);
						DropReply reply = readReply(r);
						if (reply.progress != null && reply.progress.done != null)
						{
							progress.accept(reply.progress);
						}
						return;
					}
					if (r.code() == 429 || r.code() >= 500)
					{
						retryLater(drop);
						return;
					}
					Object error = readReply(r).error;
					chat.accept(drop.item + " was not saved: " + (error == null ? "error " + r.code() : error));
				}
			}
		});
	}

	private void retryLater(Drop drop)
	{
		if (drop.attempts >= MAX_ATTEMPTS)
		{
			chat.accept(drop.item + " could not be sent to the bingo site. Keep your screenshot as proof.");
			return;
		}
		if (drop.attempts == 1)
		{
			chat.accept("Could not reach the bingo site. " + drop.item + " will be sent when it is back.");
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

	private DropReply readReply(Response r)
	{
		try
		{
			DropReply d = r.body() == null ? null : gson.fromJson(r.body().charStream(), DropReply.class);
			return d == null ? new DropReply() : d;
		}
		catch (Exception e)
		{
			return new DropReply();
		}
	}

	private Map<?, ?> parse(Response r)
	{
		try
		{
			Map<?, ?> m = r.body() == null ? null : gson.fromJson(r.body().charStream(), Map.class);
			return m == null ? new HashMap<>() : m;
		}
		catch (Exception e)
		{
			return new HashMap<>();
		}
	}

	/** Screenshot -> base64 JPEG, scaled down to keep uploads small. */
	static String toJpegBase64(BufferedImage src) throws IOException
	{
		double scale = Math.min(1.0, (double) MAX_WIDTH / src.getWidth());
		int w = Math.max(1, (int) Math.round(src.getWidth() * scale));
		int h = Math.max(1, (int) Math.round(src.getHeight() * scale));
		BufferedImage rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = rgb.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(src, 0, 0, w, h, null);
		g.dispose();

		byte[] bytes = encode(rgb, 0.8f);
		if (bytes.length > MAX_BYTES)
		{
			bytes = encode(rgb, 0.5f);
		}
		return Base64.getEncoder().encodeToString(bytes);
	}

	private static byte[] encode(BufferedImage img, float quality) throws IOException
	{
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ImageOutputStream ios = ImageIO.createImageOutputStream(out))
		{
			writer.setOutput(ios);
			ImageWriteParam p = writer.getDefaultWriteParam();
			p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			p.setCompressionQuality(quality);
			writer.write(null, new IIOImage(img, null, null), p);
		}
		finally
		{
			writer.dispose();
		}
		return out.toByteArray();
	}
}
