package com.pilepicker;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Pile Picker (Client-Teil): Taste K oeffnet das Prioritaets-Menue. */
public class PilePickerClient implements ClientModInitializer {

	/** Prioritaetsliste (Item-IDs), Index 0 = wird zuerst aufgehoben. */
	public static final List<String> PRIORITY = new ArrayList<>();

	private static KeyMapping openKey;

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(
				Identifier.fromNamespaceAndPath("pilepicker", "main"));
		openKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.pilepicker.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, category));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openKey.consumeClick()) {
				if (client.player != null && client.screen == null) {
					client.setScreen(new PileScreen());
				}
			}
		});

		// Beim Beitreten die gespeicherte Liste erneut an den Server schicken
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> sendToServer());
	}

	static void sendToServer() {
		if (ClientPlayNetworking.canSend(PilePicker.SetPriorityPayload.TYPE)) {
			ClientPlayNetworking.send(new PilePicker.SetPriorityPayload(new ArrayList<>(PRIORITY)));
		}
	}

	/** Das Menue: zeigt alle Item-Arten in der Naehe, Klick = Prioritaet setzen/entfernen. */
	static class PileScreen extends Screen {

		private record Entry(String id, ItemStack stack) {}

		private final List<Entry> entries = new ArrayList<>();
		private final List<Button> buttons = new ArrayList<>();

		PileScreen() {
			super(Component.literal("Pile Picker: Aufheb-Reihenfolge"));
		}

		@Override
		protected void init() {
			entries.clear();
			buttons.clear();

			Minecraft mc = Minecraft.getInstance();
			Map<String, ItemStack> found = new TreeMap<>();
			if (mc.player != null && mc.level != null) {
				for (ItemEntity e : mc.level.getEntitiesOfClass(
						ItemEntity.class, mc.player.getBoundingBox().inflate(PilePicker.HOLD_RADIUS))) {
					ItemStack s = e.getItem();
					String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
					ItemStack agg = found.get(id);
					if (agg == null) {
						found.put(id, s.copy());
					} else {
						agg.grow(s.getCount());
					}
				}
			}
			for (Map.Entry<String, ItemStack> en : found.entrySet()) {
				entries.add(new Entry(en.getKey(), en.getValue()));
			}

			int rowsPerCol = Math.max(1, (this.height - 110) / 24);
			int cols = Math.max(1, (entries.size() + rowsPerCol - 1) / rowsPerCol);
			int colW = 270;
			int startX = this.width / 2 - cols * colW / 2 + 28;

			for (int i = 0; i < entries.size(); i++) {
				final Entry entry = entries.get(i);
				int col = i / rowsPerCol;
				int row = i % rowsPerCol;
				Button b = Button.builder(label(entry), btn -> {
					if (PRIORITY.contains(entry.id())) {
						PRIORITY.remove(entry.id());
					} else {
						PRIORITY.add(entry.id());
					}
					sendToServer();
					refreshLabels();
				}).bounds(startX + col * colW, 44 + row * 24, 220, 20).build();
				this.addRenderableWidget(b);
				buttons.add(b);
			}

			this.addRenderableWidget(Button.builder(Component.literal("Zuruecksetzen"), b -> {
				PRIORITY.clear();
				sendToServer();
				refreshLabels();
			}).bounds(this.width / 2 - 105, this.height - 40, 100, 20).build());

			this.addRenderableWidget(Button.builder(Component.literal("Fertig"), b -> this.onClose())
					.bounds(this.width / 2 + 5, this.height - 40, 100, 20).build());
		}

		private Component label(Entry entry) {
			int idx = PRIORITY.indexOf(entry.id());
			String prefix = idx >= 0 ? "[" + (idx + 1) + "] " : "[ ] ";
			return Component.literal(prefix + entry.stack().getHoverName().getString()
					+ " x" + entry.stack().getCount());
		}

		private void refreshLabels() {
			for (int i = 0; i < buttons.size(); i++) {
				buttons.get(i).setMessage(label(entries.get(i)));
			}
		}

		@Override
		public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
			super.render(graphics, mouseX, mouseY, partialTick);
			graphics.drawCenteredString(this.font, this.title, this.width / 2, 12, 0xFFFFFFFF);
			graphics.drawCenteredString(this.font,
					Component.literal("Klicke Items in der gewuenschten Reihenfolge an: [1] wird zuerst aufgehoben."),
					this.width / 2, 26, 0xFFAAAAAA);
			if (entries.isEmpty()) {
				graphics.drawCenteredString(this.font,
						Component.literal("Keine Items in der Naehe."), this.width / 2, this.height / 2, 0xFFFFFFFF);
			}
			for (int i = 0; i < buttons.size(); i++) {
				Button b = buttons.get(i);
				graphics.renderItem(entries.get(i).stack(), b.getX() - 22, b.getY() + 2);
			}
		}
	}
}
