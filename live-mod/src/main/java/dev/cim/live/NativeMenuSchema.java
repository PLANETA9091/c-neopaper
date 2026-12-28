package dev.cim.live;

import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.core.registries.BuiltInRegistries;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/** Evidence from the real open native menu, never reconstructed from a block ID.
 * Cross-reference the client source registrations using identity of MenuType,
 * and expose native semantic groups for declarative slot layout families.
 */
final class NativeMenuSchema {
    private NativeMenuSchema() {}

    static String describe(AbstractContainerMenu menu,Object playerInventory) throws ReflectiveOperationException {
        if (menu == null) return "none\n";
        MenuType<?> type = menu.getType();
        StringBuilder out = new StringBuilder("menu-layout\t")
                .append(BuiltInRegistries.MENU.getKey(type)).append('\t')
                .append(menu.getClass().getName()).append('\n');
        // Real source registration field identity, not a guessed registry name.
        for (var field : menu.getClass().getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && MenuType.class.isAssignableFrom(field.getType())
                    && field.get(null) == type) {
                out.append("menu-field\t").append(field.getDeclaringClass().getName().replace('.', '/'))
                        .append('.').append(field.getName()).append('\n');
            }
        }
        // Universal identity comes from the actual active native Slot objects.
        // Presentation coordinate/semantic APIs are optional and separate.
        for(int i=0;i<menu.slots.size();i++){
            Slot slot=menu.slots.get(i);if(!slot.isActive())continue;
            out.append("slot-native\t").append(i).append('\t').append(slot.getContainerSlot())
                .append('\t').append(slot.container==playerInventory?"player":"menu")
                .append('\t').append(slot.getClass().getName()).append('\n');
        }
        // Public semantic API shape shared by all menus of this source family.
        // If a menu does not expose it, don't invent a semantic or slot index.
        Method semantic;
        try {
            semantic = menu.getClass().getMethod("getSlotSemantic", Slot.class);
        } catch (NoSuchMethodException absent) {
            return out.append("semantic-gap\tno native public semantic API\n").toString();
        }
        Class<?> semanticType = semantic.getReturnType();
        Method id = semanticType.getMethod("id");
        Method group = menu.getClass().getMethod("getSlots", semanticType);
        if (id.getReturnType() != String.class || !List.class.isAssignableFrom(group.getReturnType())) {
            return out.append("semantic-gap\tunrecognized native semantic shape\n").toString();
        }
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (!slot.isActive()) continue;
            Object s = semantic.invoke(menu, slot);
            if (s == null) {
                out.append("slot-gap\t").append(i).append("\tno native semantic\n");
                continue;
            }
            Object value = id.invoke(s);
            List<?> peers = (List<?>) group.invoke(menu, s);
            int order = -1;
            for (int j = 0; j < peers.size(); j++) if (peers.get(j) == slot) { order = j; break; }
            if (!(value instanceof String name) || !name.matches("[A-Za-z0-9_:.\\-]+") || order < 0) {
                out.append("slot-gap\t").append(i).append("\tinvalid native semantic membership\n");
                continue;
            }
            // Source resizable slots require a separate native layout contract.
            boolean resizable;
            try { slot.getClass().getMethod("getStyleId"); resizable=true; }
            catch (NoSuchMethodException absent) { resizable=false; }
            out.append("slot-semantic\t").append(i).append('\t').append(name).append('\t')
                    .append(order).append('\t').append(resizable ? "resizable" : "fixed").append('\n');
            appendIcon(out,slot,i);
        }
        return out.toString();
    }

    /** Source slot icon is an actual enum identity (not inferred from the
     * semantic). The native client paints it only when the slot requests it. */
    private static void appendIcon(StringBuilder out,Slot slot,int index) throws ReflectiveOperationException {
        Method get;
        try { get=slot.getClass().getMethod("getIcon"); }
        catch (NoSuchMethodException absent) { return; }
        Object value=get.invoke(slot);
        if(value==null)return;
        if(!(value instanceof Enum<?> icon)) {
            out.append("slot-icon-gap\t").append(index).append("\tunknown native icon shape\n");
            return;
        }
        float opacity=((Number)slot.getClass().getMethod("getOpacityOfIcon").invoke(slot)).floatValue();
        boolean withItem=(Boolean)slot.getClass().getMethod("renderIconWithItem").invoke(slot);
        boolean enabled=(Boolean)slot.getClass().getMethod("isSlotEnabled").invoke(slot);
        out.append("slot-icon\t").append(index).append('\t')
            .append(icon.getDeclaringClass().getName().replace('.', '/')).append('.').append(icon.name())
            .append('\t').append(opacity).append('\t').append(withItem).append('\t').append(enabled).append('\n');
    }
}
