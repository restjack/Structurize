package com.ldtteam.structurize.network.messages.splitting;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.ldtteam.structurize.api.util.Log;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Holds the frames of split messages until the last one arrives. Frames are kept apart by sender, and what a player can have waiting here is limited;
 * the client's own frames from the server (structure packs) are not limited.
 */
public class SplitMessageCache
{
    /**
     * The most bytes a server holds for one player, and so the largest message it takes from a player. The largest message a client sends is the
     * player's own blueprint; the largest shipped blueprint has less than 30 kB.
     */
    public static final int MAX_BYTES_PER_PLAYER = 8 * 1024 * 1024;

    /**
     * The most frames a server holds for one player (a client's frames have 30000 bytes, so the byte limit needs 280).
     */
    public static final int MAX_FRAMES_PER_PLAYER = 512;

    /**
     * A message in progress.
     * @param player the player who sends it, null for the server.
     * @param communicationId the sender's number for the message.
     */
    private record Key(@Nullable UUID player, int communicationId) {}

    private final Cache<Key, Map<Integer, byte[]>> messages = CacheBuilder.newBuilder().expireAfterAccess(1, TimeUnit.MINUTES).build();

    /**
     * Add a received frame.
     *
     * @param player          the player who sent it, null for the server.
     * @param communicationId the sender's number for the message.
     * @param packetIndex     the index of the frame in the message.
     * @param terminator      if this is the last frame.
     * @param payload         the content of the frame.
     * @return the whole message if this was the last frame and no other is missing, else null.
     */
    public synchronized byte @Nullable [] add(@Nullable final UUID player, final int communicationId, final int packetIndex, final boolean terminator, final byte[] payload)
    {
        final Key key = new Key(player, communicationId);
        if (player != null && !hasRoom(player, payload.length))
        {
            Log.getLogger().warn("Dropped a split message from {}: more than {} bytes or {} frames", player, MAX_BYTES_PER_PLAYER, MAX_FRAMES_PER_PLAYER);
            clear(player);
            return null;
        }

        Map<Integer, byte[]> frames = messages.getIfPresent(key);
        if (frames == null)
        {
            frames = new HashMap<>();
            messages.put(key, frames);
        }
        frames.put(packetIndex, payload);

        if (!terminator)
        {
            return null;
        }

        messages.invalidate(key);
        // Frames arrive in order, so one is missing only if the message was dropped or expired.
        return frames.size() == packetIndex + 1 ? SplitPacketMessage.assemble(frames) : null;
    }

    private boolean hasRoom(final UUID player, final int length)
    {
        long bytes = length;
        int frames = 1;
        for (final Map.Entry<Key, Map<Integer, byte[]>> entry : messages.asMap().entrySet())
        {
            if (player.equals(entry.getKey().player()))
            {
                for (final byte[] payload : entry.getValue().values())
                {
                    bytes += payload.length;
                    frames++;
                }
            }
        }
        return bytes <= MAX_BYTES_PER_PLAYER && frames <= MAX_FRAMES_PER_PLAYER;
    }

    /**
     * Forget all frames of a player.
     *
     * @param player the player.
     */
    public synchronized void clear(final UUID player)
    {
        messages.asMap().keySet().removeIf(key -> player.equals(key.player()));
    }
}
