package com.ldtteam.structurize.network;

import com.ldtteam.structurize.network.messages.splitting.SplitMessageCache;
import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * Split messages come back whole or not at all, and the frames waiting for one player are limited.
 */
public class SplitMessageCacheTest
{
    private static final int  FRAME = 30000;
    private static final UUID ONE   = new UUID(0, 1);
    private static final UUID TWO   = new UUID(0, 2);

    private final SplitMessageCache cache = new SplitMessageCache();

    @Test
    public void joinsFramesOfEachSender()
    {
        assertNull(cache.add(ONE, 0, 0, false, new byte[] {1}));
        assertNull(cache.add(TWO, 0, 0, false, new byte[] {2}));
        assertNull(cache.add(null, 0, 0, false, new byte[] {3}));
        assertArrayEquals(new byte[] {1, 10}, cache.add(ONE, 0, 1, true, new byte[] {10}));
        assertArrayEquals(new byte[] {2, 20}, cache.add(TWO, 0, 1, true, new byte[] {20}));
        assertArrayEquals(new byte[] {3, 30}, cache.add(null, 0, 1, true, new byte[] {30}));
    }

    @Test
    public void takesTheLargestMessageOfAPlayer()
    {
        assertEquals(SplitMessageCache.MAX_BYTES_PER_PLAYER, send(ONE, 0, SplitMessageCache.MAX_BYTES_PER_PLAYER).length);
        // and again: a finished message no longer counts
        assertNotNull(send(ONE, 1, SplitMessageCache.MAX_BYTES_PER_PLAYER));
    }

    @Test
    public void dropsAMessageAboveTheLimit()
    {
        assertNull(cache.add(TWO, 0, 0, false, new byte[] {2}));
        assertNull(send(ONE, 0, SplitMessageCache.MAX_BYTES_PER_PLAYER + 1));
        assertNull(send(ONE, 1, 3 * SplitMessageCache.MAX_BYTES_PER_PLAYER));
        // the player can go on, and other players are not affected
        assertNotNull(send(ONE, 2, 100_000));
        assertArrayEquals(new byte[] {2, 20}, cache.add(TWO, 0, 1, true, new byte[] {20}));
    }

    @Test
    public void limitsFramesOverAllMessagesOfAPlayer()
    {
        for (int i = 0; i < SplitMessageCache.MAX_FRAMES_PER_PLAYER; i++)
        {
            assertNull(cache.add(ONE, i, 0, false, new byte[0]));
        }
        // one more drops them all
        assertNull(cache.add(ONE, -1, 0, false, new byte[0]));
        assertNull(cache.add(ONE, 0, 1, true, new byte[] {1}));
    }

    @Test
    public void doesNotLimitTheServersMessages()
    {
        assertEquals(5 * SplitMessageCache.MAX_BYTES_PER_PLAYER, send(null, 0, 5 * SplitMessageCache.MAX_BYTES_PER_PLAYER).length);
    }

    @Test
    public void forgetsAPlayer()
    {
        cache.add(ONE, 0, 0, false, new byte[] {1});
        cache.add(TWO, 0, 0, false, new byte[] {2});
        cache.clear(ONE);
        assertNull(cache.add(ONE, 0, 1, true, new byte[] {10}));
        assertArrayEquals(new byte[] {2, 20}, cache.add(TWO, 0, 1, true, new byte[] {20}));
    }

    private byte[] send(final UUID player, final int id, final int size)
    {
        byte[] result = null;
        for (int index = 0, sent = 0; sent < size; index++)
        {
            final int length = Math.min(FRAME, size - sent);
            sent += length;
            result = cache.add(player, id, index, sent == size, new byte[length]);
        }
        return result;
    }
}
