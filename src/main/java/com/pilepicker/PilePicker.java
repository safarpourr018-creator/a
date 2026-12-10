package com.pilepicker;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pile Picker (Server-Teil): Jeder Spieler hat eine Prioritaetsliste von Item-Typen.
 * Liegen Items in der Naehe, werden alle Items mit niedrigerer Prioritaet kurz gesperrt,
 * bis die Items mit der hoechsten Prioritaet aufgehoben wurden.
 */
public class PilePicker implements ModInitializer {

	/** Im Umkreis (Bloecke) um den Spieler gilt die Prioritaet. */
	public static final double HOLD_RADIUS = 4.0;
	private static final int MAX_ENTRIES = 32;

	/** Netzwerk-Paket: Client -> Server, enthaelt die Item-IDs in Prioritaetsreihenfolge. */
	public record SetPriorityPayload(List<String> items) implements CustomPacketPayload {
		public static final CustomPacketPayload.Type<SetPriorityPayload> TYPE =
				new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("pilepicker", "set_priority"));

		public static final StreamCodec<RegistryFriendlyByteBuf, SetPriorityPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()),
				SetPriorityPayload::items,
				SetPriorityPayload::new);

		@Override
		public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	private final Map<UUID, List<String>> priorities = new ConcurrentHashMap<>();

	@Override
	public void onInitialize() {
		PayloadTypeRegistry.playC2S().register(SetPriorityPayload.TYPE, SetPriorityPayload.CODEC);

		ServerPlayNetworking.registerGlobalReceiver(SetPriorityPayload.TYPE, (payload, context) -> {
			List<String> clean = new ArrayList<>();
			for (String id : payload.items()) {
				if (clean.size() >= MAX_ENTRIES) break;
				if (id != null && id.length() <= 100 && !clean.contains(id)) clean.add(id);
			}
			priorities.put(context.player().getUUID(), clean);
		});

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			List<ServerPlayer> players = server.getPlayerList().getPlayers();
			for (ServerPlayer player : players) {
				applyPriority(player);
			}
			priorities.keySet().removeIf(id -> players.stream().noneMatch(p -> p.getUUID().equals(id)));
		});
	}

	private void applyPriority(ServerPlayer player) {
		List<String> prio = priorities.get(player.getUUID());
		if (prio == null || prio.isEmpty()) return;

		List<ItemEntity> items = player.level().getEntitiesOfClass(
				ItemEntity.class, player.getBoundingBox().inflate(HOLD_RADIUS));

		int best = Integer.MAX_VALUE;
		for (ItemEntity e : items) {
			best = Math.min(best, rank(prio, e));
		}
		if (best == Integer.MAX_VALUE) return; // kein Prioritaets-Item in der Naehe

		for (ItemEntity e : items) {
			if (rank(prio, e) > best) {
				e.setPickUpDelay(3); // kurz sperren, wird jeden Tick erneuert
			}
		}
	}

	private static int rank(List<String> prio, ItemEntity e) {
		String id = BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString();
		int idx = prio.indexOf(id);
		return idx < 0 ? Integer.MAX_VALUE : idx;
	}
}
