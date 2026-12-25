package com.ldtteam.structurize.network.messages;

import com.ldtteam.structurize.api.util.Log;
import com.ldtteam.structurize.blockentities.interfaces.IBlueprintDataProviderBE;
import com.ldtteam.structurize.items.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.LogicalSide;
import com.ldtteam.structurize.network.NetworkContext;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Messages for adding or removing a tag
 */
public class AddRemoveTagMessage implements IMessage
{
    /**
     * The longest tag that can be added (the tag tool's window takes 30 characters).
     */
    private static final int MAX_TAG_LENGTH = 64;

    /**
     * The most tags one block entity takes.
     */
    private static final int MAX_TAGS = 1024;

    /**
     * How far from the block entity the player may be: the tag tool works anywhere in a building.
     */
    private static final int MAX_DISTANCE = 128;

    /**
     * Whether we add or remove a tag
     */
    private boolean add = false;

    /**
     * The tag to use
     */
    private String tag = "";

    /**
     * THe te's position
     */
    private final BlockPos anchorPos;

    /**
     * The tags blockpos
     */
    private final BlockPos tagPos;

    /**
     * Empty constructor used when registering the
     */
    public AddRemoveTagMessage(final FriendlyByteBuf buf)
    {
        this.add = buf.readBoolean();
        this.tag = buf.readUtf(32767);
        this.anchorPos = buf.readBlockPos();
        this.tagPos = buf.readBlockPos();
    }

    public AddRemoveTagMessage(final boolean add, final String tag, final BlockPos tagPos, final BlockPos anchorPos)
    {
        this.anchorPos = anchorPos;
        this.tagPos = tagPos;
        this.add = add;
        this.tag = tag;
    }

    @Override
    public void toBytes(final FriendlyByteBuf buf)
    {
        buf.writeBoolean(add);
        buf.writeUtf(tag);
        buf.writeBlockPos(anchorPos);
        buf.writeBlockPos(tagPos);
    }

    @Nullable
    @Override
    public LogicalSide getExecutionSide()
    {
        return LogicalSide.SERVER;
    }

    @Override
    public void onExecute(final NetworkContext ctxIn, final boolean isLogicalServer)
    {
        if (ctxIn.getSender() == null)
        {
            return;
        }

        final ServerPlayer player = ctxIn.getSender();
        if (!player.isCreative() && !player.getMainHandItem().is(ModItems.tagTool.get()) && !player.getOffhandItem().is(ModItems.tagTool.get()))
        {
            return;
        }

        if (!anchorPos.closerToCenterThan(player.position(), MAX_DISTANCE) || !player.level().isLoaded(anchorPos))
        {
            return;
        }

        final BlockEntity te = player.level().getBlockEntity(anchorPos);
        if (te instanceof IBlueprintDataProviderBE)
        {
            final IBlueprintDataProviderBE dataTE = (IBlueprintDataProviderBE) te;
            if (add)
            {
                if (tag.length() <= MAX_TAG_LENGTH && dataTE.getPositionedTags().values().stream().mapToInt(List::size).sum() < MAX_TAGS)
                {
                    dataTE.addTag(tagPos, tag);
                }
            }
            else
            {
                dataTE.removeTag(tagPos, tag);
            }
        }
        else
        {
            Log.getLogger().info("Tried to add data tag to invalid tileentity:" + te);
        }
    }
}
