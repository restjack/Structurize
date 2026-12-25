package com.ldtteam.structurize.storage;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ldtteam.structurize.Network;
import com.ldtteam.structurize.Structurize;
import com.ldtteam.structurize.api.util.Log;
import com.ldtteam.structurize.api.util.Utils;
import com.ldtteam.structurize.api.util.constant.Constants;
import com.ldtteam.structurize.blocks.interfaces.ISpecialCreativeHandlerAnchorBlock;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.management.Manager;
import com.ldtteam.structurize.network.messages.BlueprintSyncMessage;
import com.ldtteam.structurize.network.messages.BuildToolPlacementMessage;
import com.ldtteam.structurize.network.messages.ClientBlueprintRequestMessage;
import com.ldtteam.structurize.operations.PlaceStructureOperation;
import com.ldtteam.structurize.placement.StructurePlacer;
import com.ldtteam.structurize.placement.structure.CreativeStructureHandler;
import com.ldtteam.structurize.placement.structure.IStructureHandler;
import com.ldtteam.structurize.util.IOPool;
import com.ldtteam.structurize.util.PlacementSettings;
import com.ldtteam.structurize.util.RotationMirror;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModInfo;
import org.apache.commons.io.FilenameUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.ldtteam.structurize.api.util.constant.Constants.*;

/**
 * Class where blueprint placement is handled.
 */
public class BlueprintPlacementHandling
{
    /**
     * The most blueprints the server waits for from one player; a new request replaces the oldest.
     */
    private static final int MAX_PENDING_UPLOADS = 16;

    /**
     * The most memory the unpacked data of a player's blueprint may take, far above what a scan at the highest block limit needs.
     */
    private static final long MAX_UNPACKED_UPLOAD = 256L * 1024 * 1024;

    /**
     * The blueprints the server asked each player for. Only used on the server thread.
     */
    private static final Map<UUID, Set<PendingUpload>> pendingUploads = new HashMap<>();

    /**
     * A placement the server needs the player's blueprint for; the client answers with the same data.
     */
    private record PendingUpload(BuildToolPlacementMessage.HandlerType type, String handlerId, String structurePackId, String blueprintPath, BlockPos pos, Rotation rotation, Mirror mirror)
    {
        private PendingUpload
        {
            // The received answer has a normalized path.
            blueprintPath = FilenameUtils.normalize(blueprintPath);
        }
    }

    /**
     * Handle placement with the help of a placement message.
     * @param message the placement message.
     */
    public static void handlePlacement(final BuildToolPlacementMessage message)
    {
        if (!StructurePacks.hasPack(message.structurePackId))
        {
            if (!Structurize.getConfig().getServer().allowPlayerSchematics.get())
            {
                return;
            }

            final Set<PendingUpload> pending = pendingUploads.computeIfAbsent(message.player.getUUID(), uuid -> new LinkedHashSet<>());
            pending.add(new PendingUpload(message.type, message.handlerId, message.structurePackId, message.blueprintPath, message.pos, message.rotation, message.mirror));
            if (pending.size() > MAX_PENDING_UPLOADS)
            {
                pending.remove(pending.iterator().next());
            }
            Network.getNetwork().sendToPlayer(new ClientBlueprintRequestMessage(message), message.player);
        }
        else
        {
            ServerFutureProcessor.queueBlueprint(new ServerFutureProcessor.BlueprintProcessingData(StructurePacks.getBlueprintFuture(message.structurePackId, message.blueprintPath),
              message.world, (blueprint) -> process(blueprint, message)));
        }
    }

    /**
     * Do the actual on-thread placement of the blueprint.
     * @param blueprint the blueprint.
     * @param message the context.
     */
    private static void process(final @Nullable Blueprint blueprint, final @NotNull BuildToolPlacementMessage message)
    {
        if (blueprint == null)
        {
            Log.getLogger().warn("Couldn't retrieve blueprint: " + message.blueprintPath);
            return;
        }
        if (message.type == BuildToolPlacementMessage.HandlerType.Survival)
        {
            final ISurvivalBlueprintHandler handler = SurvivalBlueprintHandlers.getHandler(message.handlerId);
            if (handler != null)
            {
                handler.handle(blueprint,
                        message.structurePackId,
                        message.blueprintPath,
                        message.clientPack,
                        message.world,
                        message.player,
                        message.pos,
                        new PlacementSettings(message.mirror, message.rotation));
            }
            return;
        }

        // Complete and Pretty place the blueprint at once and for free.
        if (!message.player.isCreative())
        {
            return;
        }

        Utils.playSuccessSound(message.player);
        final BlockState anchor = blueprint.getBlockState(blueprint.getPrimaryBlockOffset());
        blueprint.setRotationMirror(RotationMirror.of(message.rotation, message.mirror), message.world);

        final IStructureHandler structure;
        if (anchor.getBlock() instanceof ISpecialCreativeHandlerAnchorBlock)
        {
           if (!((ISpecialCreativeHandlerAnchorBlock) anchor.getBlock()).setup(message.player, message.world, message.pos, blueprint, new PlacementSettings(message.mirror, message.rotation),
              message.type == BuildToolPlacementMessage.HandlerType.Pretty, message.structurePackId, message.blueprintPath))
           {
               return;
           }
            structure =
              ((ISpecialCreativeHandlerAnchorBlock) anchor.getBlock()).getStructureHandler(message.world, message.pos, blueprint, new PlacementSettings(message.mirror, message.rotation),
                message.type == BuildToolPlacementMessage.HandlerType.Pretty);
        }
        else
        {
            structure = new CreativeStructureHandler(message.world,
              message.pos,
              blueprint,
              new PlacementSettings(message.mirror, message.rotation),
              message.type == BuildToolPlacementMessage.HandlerType.Pretty);
        }

        final StructurePlacer instantPlacer = new StructurePlacer(structure);
        Manager.addToQueue(new PlaceStructureOperation(instantPlacer, message.player));
    }

    /**
     * Forget the blueprints the server asked a player for.
     * @param player the player who left.
     */
    public static void onPlayerLogout(final UUID player)
    {
        pendingUploads.remove(player);
    }

    /**
     * Get the file a player's blueprint is stored in.
     * @param playerFolder the folder of the player's packs.
     * @param structurePackId the pack id the client sent, which has to be a plain folder name.
     * @param blueprintPath the path the client sent, which has to be a relative path to a blueprint file.
     * @return the file inside the pack's folder, or null if the pack id or path is not valid.
     */
    @Nullable
    static Path getUploadPath(final Path playerFolder, final String structurePackId, @Nullable final String blueprintPath)
    {
        if (structurePackId.isBlank() || structurePackId.equals(".") || structurePackId.contains("..") || structurePackId.contains("/") || structurePackId.contains("\\")
              || blueprintPath == null || !blueprintPath.endsWith(".blueprint"))
        {
            return null;
        }

        try
        {
            final Path packFolder = playerFolder.resolve(structurePackId);
            final Path path = packFolder.resolve(blueprintPath);
            // Not returned normalized: the pack finds its files by the start of their path.
            return packFolder.normalize().startsWith(playerFolder.normalize()) && path.normalize().startsWith(packFolder.normalize()) ? path : null;
        }
        catch (final InvalidPathException e)
        {
            return null;
        }
    }

    /**
     * Handle placement and store the received client blueprint.
     * @param blueprintSyncMessage the message with all the data.
     */
    public static void handlePlacement(final BlueprintSyncMessage blueprintSyncMessage, final ServerPlayer player)
    {
        final Set<PendingUpload> pending = pendingUploads.get(player.getUUID());
        if (pending == null || !pending.remove(new PendingUpload(blueprintSyncMessage.type,
          blueprintSyncMessage.handlerId,
          blueprintSyncMessage.structurePackId,
          blueprintSyncMessage.blueprintPath,
          blueprintSyncMessage.pos,
          blueprintSyncMessage.rotation,
          blueprintSyncMessage.mirror)))
        {
            Log.getLogger().warn("Ignored a blueprint the server did not ask for from {}", player.getUUID());
            return;
        }

        final Path playerFolder = new File(".").toPath()
          .resolve(BLUEPRINT_FOLDER)
          .resolve(CLIENT_FOLDER)
          .resolve(player.getUUID().toString());
        final Path blueprintPath = getUploadPath(playerFolder, blueprintSyncMessage.structurePackId, blueprintSyncMessage.blueprintPath);
        if (blueprintPath == null)
        {
            Log.getLogger().warn("Ignored a blueprint with an invalid pack name or path from {}", player.getUUID());
            return;
        }

        ServerFutureProcessor.queueBlueprint(new ServerFutureProcessor.BlueprintProcessingData(IOPool.submit(() ->
        {
            try
            {
                NbtIo.readCompressed(new ByteArrayInputStream(blueprintSyncMessage.blueprintData), NbtAccounter.create(MAX_UNPACKED_UPLOAD));
            }
            catch (final IOException | RuntimeException e)
            {
                Log.getLogger().warn("Ignored blueprint data that can't be read from {}", player.getUUID(), e);
                return null;
            }

            final Path blueprintParentPath = playerFolder.resolve(blueprintSyncMessage.structurePackId);
            final String packId = player.getUUID() + blueprintSyncMessage.structurePackId;
            blueprintSyncMessage.structurePackId = packId;

            try
            {
                Files.createDirectories(blueprintPath.getParent());

                JsonObject jsonObject = new JsonObject();
                jsonObject.addProperty("version", 1);
                jsonObject.addProperty("pack-format", 1);
                jsonObject.addProperty("desc", "Local Dummy");
                final JsonArray authorArray = new JsonArray();
                jsonObject.add("authors", authorArray);
                final JsonArray modsArray = new JsonArray();
                modsArray.add(Constants.MOD_ID);
                jsonObject.add("mods", modsArray);
                jsonObject.addProperty("name", packId);
                jsonObject.addProperty("icon",  "");

                Files.write(blueprintParentPath.resolve("pack.json"), jsonObject.toString().getBytes());

                final List<String> modList = new ArrayList<>();
                for (IModInfo mod : ModList.get().getMods())
                {
                    modList.add(mod.getModId());
                }

                StructurePacks.discoverPackAtPath(blueprintParentPath, false, modList, true, LOCAL);
            }
            catch (IOException e)
            {
                Log.getLogger().error("Failed to create folder structure for client blueprint: " + blueprintSyncMessage.blueprintPath, e);
                return null;
            }

            try
            {
                Files.write(blueprintPath, blueprintSyncMessage.blueprintData);
            }
            catch (IOException e)
            {
                Log.getLogger().error("Failed to save blueprint file for client blueprint: " + blueprintSyncMessage.blueprintPath, e);
            }

            return StructurePacks.getBlueprint(packId, blueprintPath);
        }), player.level(), blueprint -> process(blueprint, new BuildToolPlacementMessage(blueprintSyncMessage, player, player.level()))));
    }
}
