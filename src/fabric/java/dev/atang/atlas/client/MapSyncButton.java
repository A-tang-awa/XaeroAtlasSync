package dev.atang.atlas.client;

import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.util.function.Supplier;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.LoggerFactory;
import xaero.map.gui.GuiMap;
import xaero.map.gui.GuiTexturedButton;

/** Use Xaero's own icon button so focus, hover, tooltips and hidden UI follow the map. */
final class MapSyncButton {
    private static final int CELL = 20, ICON = 16;
    private static final Identifier TEXTURE =
            Identifier.fromNamespaceAndPath("xaero_atlas_sync", "textures/gui/sync.png");

    private MapSyncButton() {}

    static void add(GuiMap map, Button.OnPress action) {
        try {
            map.addButton(create(slot(map),action));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LoggerFactory.getLogger("AtlasSync").error("Cannot attach the Xaero map sync button", e);
        }
    }

    // Prefer the gap between the coordinate jump and dimension controls. Respect other add-ons.
    private static int slot(GuiMap map) {
        for (int y = map.height - 4 * CELL; y >= 30; y -= CELL) {
            boolean free = true;
            for (var child : map.children()) {
                if (child instanceof AbstractWidget w && w.visible && w.getX() < CELL && w.getX()+w.getWidth() > 0
                        && w.getY() < y+CELL && w.getY()+w.getHeight() > y) {
                    free = false;
                    break;
                }
            }
            if (free) return y;
        }
        return 30;
    }

    // Xaero moved CursorBox to XaeroLib's Tooltip independently of Minecraft versions.
    // Ask the installed button for its Supplier type. Older builds assume a 256px texture.
    private static GuiTexturedButton create(int y, Button.OnPress action) throws ReflectiveOperationException {
        for (Constructor<?> constructor : GuiTexturedButton.class.getConstructors()) {
            int count = constructor.getParameterCount();
            if (count != 11 && count != 13) continue;
            if (!(constructor.getGenericParameterTypes()[10] instanceof ParameterizedType supplier)
                    || supplier.getRawType() != Supplier.class
                    || !(supplier.getActualTypeArguments()[0] instanceof Class<?> tooltip)) continue;
            Object label = tooltip.getConstructor(Component.class).newInstance(Component.translatable("atlas.button"));
            Supplier<?> hint = () -> label;
            if (count == 11)
                return (GuiTexturedButton) constructor.newInstance(0,y,CELL,CELL,0,0,ICON,ICON,TEXTURE,action,hint);
            return (GuiTexturedButton) constructor.newInstance(0,y,CELL,CELL,0,0,ICON,ICON,TEXTURE,action,hint,256,256);
        }
        throw new NoSuchMethodException("Unsupported Xaero GuiTexturedButton constructor");
    }
}
