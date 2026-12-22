package net.celia.gensoptime.mixin;

import net.minecraft.client.GuiMessage;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(ChatComponent.class)
public interface ChatAccessor {
    @Accessor("trimmedMessages")
    List<GuiMessage.Line> gensoptime$lines();

    @Accessor("chatScrollbarPos")
    int gensoptime$scroll();
}
