package com.ldtteam.structurize.network.messages.splitting;

import com.ldtteam.structurize.Network;
import com.ldtteam.structurize.network.messages.IMessage;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.LogicalSide;
import com.ldtteam.structurize.network.NetworkContext;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Represents a class that wrappers other messages in byte form and is used to split the wrapped messages data into several chunks.
 */
public class SplitPacketMessage implements IMessage
{
    /**
     * Internal communication id. Used to indicate to what wrapped message this belongs to.
     */
    private int communicationId = -1;

    /**
     * The index of the split message in the wrapped message.
     */
    private int packetIndex = -1;

    /**
     * Indicates if this is the last message in the chain.
     */
    private boolean terminator = false;

    /**
     * The id of the message inside the splitting logic. Identical to the index codec system in SimpleChannel-
     */
    private int innerMessageId = -1;

    /**
     * The payload.
     */
    private byte[] payload;

    /**
     * The network receiving constructor.
     */
    public SplitPacketMessage(final FriendlyByteBuf buf)
    {
        this.communicationId = buf.readVarInt();
        this.packetIndex = buf.readVarInt();
        this.terminator = buf.readBoolean();
        this.innerMessageId = buf.readVarInt();
        this.payload = buf.readByteArray();
    }

    public SplitPacketMessage(final int communicationId, final int packetIndex, final boolean terminator, final int innerMessageId, final byte[] payload)
    {
        this.communicationId = communicationId;
        this.packetIndex = packetIndex;
        this.terminator = terminator;
        this.innerMessageId = innerMessageId;
        this.payload = payload;
    }

    @Override
    public void toBytes(final FriendlyByteBuf buf)
    {
        buf.writeVarInt(this.communicationId);
        buf.writeVarInt(this.packetIndex);
        buf.writeBoolean(this.terminator);
        buf.writeVarInt(this.innerMessageId);
        buf.writeByteArray(this.payload);
    }

    /**
     * Joins the received chunks in packet-index order into one array, copying each chunk once.
     */
    public static byte[] assemble(final Map<Integer, byte[]> chunks)
    {
        final List<Map.Entry<Integer, byte[]>> ordered = new ArrayList<>(chunks.entrySet());
        ordered.sort(Map.Entry.comparingByKey());
        int size = 0;
        for (final Map.Entry<Integer, byte[]> entry : ordered)
        {
            size += entry.getValue().length;
        }
        final byte[] result = new byte[size];
        int offset = 0;
        for (final Map.Entry<Integer, byte[]> entry : ordered)
        {
            System.arraycopy(entry.getValue(), 0, result, offset, entry.getValue().length);
            offset += entry.getValue().length;
        }
        return result;
    }

    @Nullable
    @Override
    public LogicalSide getExecutionSide()
    {
        return null;
    }

    @Override
    public void onExecute(final NetworkContext ctxIn, final boolean isLogicalServer)
    {
        final ServerPlayer sender = ctxIn.getSender();
        final byte[] packetData = Network.getNetwork()
            .getMessageCache()
            .add(isLogicalServer && sender != null ? sender.getUUID() : null, this.communicationId, this.packetIndex, this.terminator, this.payload);
        // Split messages are never nested.
        if (packetData != null && this.innerMessageId != 0)
        {
            Network.getNetwork().handleMessage(this.innerMessageId, packetData, ctxIn.payload());
        }
    }
}
