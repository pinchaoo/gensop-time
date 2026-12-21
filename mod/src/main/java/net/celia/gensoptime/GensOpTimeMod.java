package net.celia.gensoptime;

import com.mojang.blaze3d.platform.InputConstants;
import net.celia.gensoptime.core.Config;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Shift + clic izquierdo sobre un mensaje del chat (con el chat abierto) = copia el mensaje COMPLETO al portapapeles.
 * Solo lee lo que ya tienes en pantalla; no envía nada al servidor.
 */
public final class ChatCopy {
    private final Config cfg;
    private final Logger log;
    private boolean warned;

    private static Field trimmedField;
    private static Field scrollField;

    public ChatCopy(Config cfg, Logger log) {
        this.cfg = cfg;
        this.log = log;
    }

    public void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!(screen instanceof ChatScreen)) return;
            // Devolver false cancela el clic normal (así Shift+clic no hace otra cosa a la vez).
            ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> !handle(client, event));
        });
    }

    /** true = el clic fue nuestro (se copió algo). */
    private boolean handle(Minecraft mc, MouseButtonEvent event) {
        if (!cfg.copyEnabled) return false;
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
        if (!mc.hasShiftDown()) return false;
        try {
            String text = messageAt(mc, event.x(), event.y());
            if (text == null || text.isBlank()) return false;
            mc.keyboardHandler.setClipboard(text);
            if (cfg.copyConfirm) {
                mc.gui.getChat().addClientSystemMessage(
                        Component.literal("[GensTime] Mensaje copiado").withStyle(ChatFormatting.GRAY));
            }
            return true;
        } catch (Throwable t) {
            if (!warned) {
                warned = true;
                log.warn("No pude copiar el mensaje del chat (¿cambió algo en esta versión de Minecraft?): " + t);
            }
            return false;
        }
    }

    /** Devuelve el texto completo del mensaje que está bajo el mouse, o null si no hay ninguno. */
    private String messageAt(Minecraft mc, double mouseX, double mouseY) throws ReflectiveOperationException {
        ChatComponent chat = mc.gui.getChat();
        if (!chat.isChatFocused()) return null;

        List<GuiMessage.Line> lines = trimmed(chat);
        int scroll = scrollPos(chat);

        // Misma geometría que usa el chat de Minecraft al dibujarse.
        double scale = mc.options.chatScale().get();
        double spacing = mc.options.chatLineSpacing().get();
        int entryHeight = (int) (9.0 * (spacing + 1.0));
        int chatBottom = (int) Math.floor((mc.getWindow().getGuiScaledHeight() - 40) / scale);
        int visible = Math.min(lines.size() - scroll, chat.getLinesPerPage());
        if (visible <= 0) return null;

        double localX = mouseX / scale - 4.0;
        double localY = mouseY / scale;
        int slot = (int) Math.floor((chatBottom - localY) / entryHeight);
        if (slot < 0 || slot >= visible) return null;

        int idx = slot + scroll;
        if (idx < 0 || idx >= lines.size()) return null;

        // Hay que tocar el texto (con un poco de margen), no el espacio vacío a la derecha.
        if (localX < -4.0 || localX > mc.font.width(lines.get(idx).content()) + 8.0) return null;

        // Un mensaje largo ocupa varias líneas: el índice 0 es lo más nuevo y la línea de abajo
        // de cada mensaje tiene endOfEntry = true. Buscamos desde ahí hacia arriba.
        int bottom = idx;
        while (bottom > 0 && !lines.get(bottom).endOfEntry()) bottom--;
        int top = bottom;
        while (top + 1 < lines.size() && !lines.get(top + 1).endOfEntry()) top++;

        String original = originalText(lines.get(bottom));
        if (original != null && !original.isBlank()) return original;

        // Plan B: unir las líneas visibles del mensaje.
        StringBuilder sb = new StringBuilder();
        for (int i = top; i >= bottom; i--) {
            String part = lineText(lines.get(i).content()).strip();
            if (part.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(part);
        }
        return sb.toString();
    }

    /** Texto original del mensaje completo (sin cortes por el ancho del chat), por reflexión para ser tolerante. */
    private static String originalText(GuiMessage.Line line) {
        try {
            Method parentM = line.getClass().getMethod("parent");
            Object parent = parentM.invoke(line);
            if (parent == null) return null;
            Method contentM = parent.getClass().getMethod("content");
            Object content = contentM.invoke(parent);
            return content instanceof Component c ? c.getString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String lineText(FormattedCharSequence seq) {
        StringBuilder sb = new StringBuilder();
        seq.accept((i, style, cp) -> {
            sb.appendCodePoint(cp);
            return true;
        });
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static List<GuiMessage.Line> trimmed(ChatComponent chat) throws ReflectiveOperationException {
        if (trimmedField == null) {
            Field f = ChatComponent.class.getDeclaredField("trimmedMessages");
            f.setAccessible(true);
            trimmedField = f;
        }
        return (List<GuiMessage.Line>) trimmedField.get(chat);
    }

    private static int scrollPos(ChatComponent chat) throws ReflectiveOperationException {
        if (scrollField == null) {
            Field f = ChatComponent.class.getDeclaredField("chatScrollbarPos");
            f.setAccessible(true);
            scrollField = f;
        }
        return scrollField.getInt(chat);
    }
}
