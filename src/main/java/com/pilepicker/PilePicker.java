package com.pilepicker;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Pile Picker: Bei einem Haufen Items am Boden bestimmst du, welches Item du zuerst bekommst.
 *
 * Bedienung:
 *  - Auf den Item-Haufen schauen (mindestens MIN_PILE Items nah beieinander).
 *  - Schleichen (Shift) druecken: das naechste Item im Haufen wird ausgewaehlt (leuchtet).
 *  - Solange ein Item ausgewaehlt ist, koennen die anderen Items im Haufen nicht aufgehoben werden.
 *  - Ist das gewaehlte Item aufgehoben (oder schaust du laenger weg), wird die Sperre aufgehoben.
 */
public class PilePicker implements ModInitializer {

	/** Wie weit du den Haufen anschauen kannst (in Bloecken). */
	private static final double REACH = 5.0;
	/** Items innerhalb dieses Radius um das angeschaute Item zaehlen zum Haufen. */
	private static final double PILE_RADIUS = 1.5;
	/** Ab so vielen Items gilt es als Haufen. */
	private static final int MIN_PILE = 3;
	/** Nach so vielen Ticks ohne Blick auf den Haufen endet die Auswahl (20 Ticks = 1 Sekunde). */
	private static final int LOSE_TICKS = 60;

	private static final class State {
		ItemEntity selected;
		boolean wasSneaking;
		int lostTicks;
	}

	private final Map<UUID, State> states = new HashMap<>();

	@Override
	public void onInitialize() {
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			List<ServerPlayer> players = server.getPlayerList().getPlayers();
			for (ServerPlayer player : players) {
				tickPlayer(player);
			}
			// Daten von Spielern entfernen, die nicht mehr online sind
			states.keySet().removeIf(id -> players.stream().noneMatch(p -> p.getUUID().equals(id)));
		});
	}

	private void tickPlayer(ServerPlayer player) {
		State st = states.computeIfAbsent(player.getUUID(), id -> new State());

		boolean sneaking = player.isShiftKeyDown();
		boolean pressed = sneaking && !st.wasSneaking;
		st.wasSneaking = sneaking;

		if (st.selected != null && (st.selected.isRemoved() || st.selected.level() != player.level())) {
			clearSelection(st);
		}

		ItemEntity target = lookedAtItem(player);
		List<ItemEntity> pile = target == null ? List.of() : pileAround(target);

		if (pressed && pile.size() >= MIN_PILE) {
			int current = st.selected == null ? -1 : pile.indexOf(st.selected);
			int nextIndex = (current + 1) % pile.size();
			ItemEntity next = pile.get(nextIndex);
			select(st, next);
			announce(player, next, nextIndex, pile.size());
		} else if (st.selected != null) {
			if (pile.contains(st.selected)) {
				st.lostTicks = 0;
			} else if (++st.lostTicks > LOSE_TICKS) {
				clearSelection(st);
			}
		}

		if (st.selected != null) {
			holdOthers(st.selected);
		}
	}

	/** Das Item, auf das der Spieler gerade schaut (naechstes entlang des Blickstrahls). */
	private ItemEntity lookedAtItem(ServerPlayer player) {
		Vec3 eye = player.getEyePosition();
		Vec3 end = eye.add(player.getViewVector(1.0F).scale(REACH));
		AABB search = new AABB(eye, end).inflate(1.0);

		ItemEntity best = null;
		double bestDist = Double.MAX_VALUE;
		for (ItemEntity item : player.level().getEntitiesOfClass(ItemEntity.class, search)) {
			Optional<Vec3> hit = item.getBoundingBox().inflate(0.3).clip(eye, end);
			if (hit.isPresent()) {
				double d = eye.distanceToSqr(hit.get());
				if (d < bestDist) {
					bestDist = d;
					best = item;
				}
			}
		}
		return best;
	}

	/** Alle Items im Haufen um das Zielitem, in fester Reihenfolge (nach Entity-ID). */
	private List<ItemEntity> pileAround(ItemEntity center) {
		List<ItemEntity> pile = new ArrayList<>(center.level().getEntitiesOfClass(
				ItemEntity.class, center.getBoundingBox().inflate(PILE_RADIUS)));
		pile.sort(Comparator.comparingInt(ItemEntity::getId));
		return pile;
	}

	private void select(State st, ItemEntity item) {
		if (st.selected != null && st.selected != item) {
			st.selected.setGlowingTag(false);
		}
		st.selected = item;
		st.lostTicks = 0;
		item.setGlowingTag(true);
	}

	private void clearSelection(State st) {
		if (st.selected != null) {
			st.selected.setGlowingTag(false);
			st.selected = null;
		}
		st.lostTicks = 0;
	}

	/** Haelt die anderen Items im Haufen kurz zurueck, damit sie nicht aufgehoben werden. */
	private void holdOthers(ItemEntity selected) {
		for (ItemEntity other : selected.level().getEntitiesOfClass(
				ItemEntity.class, selected.getBoundingBox().inflate(PILE_RADIUS * 1.5), e -> e != selected)) {
			other.setPickUpDelay(3);
		}
	}

	private void announce(ServerPlayer player, ItemEntity item, int index, int total) {
		Component msg = Component.literal("Zuerst aufheben: ")
				.append(item.getItem().getHoverName())
				.append(Component.literal(" x" + item.getItem().getCount() + "  (" + (index + 1) + "/" + total + ")"));
		player.displayClientMessage(msg, true);
	}
}
