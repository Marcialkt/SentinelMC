package dev.marcialkt.sentinelmc;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Builds the buttons and backgrounds used by the menus. */
@SuppressWarnings("deprecation")
final class Items {

    private Items() {}

    static ItemStack item(Material m, String name, String... lore) {
        ItemStack i = new ItemStack(m); ItemMeta meta = i.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name); meta.setLore(Arrays.asList(lore));
            meta.addItemFlags(org.bukkit.inventory.ItemFlag.values());
            i.setItemMeta(meta);
        }
        return i;
    }

    static ItemStack itemL(Material m, String name, List<String> lore) {
        ItemStack i = new ItemStack(m); ItemMeta meta = i.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name); meta.setLore(lore);
            meta.addItemFlags(org.bukkit.inventory.ItemFlag.values());
            i.setItemMeta(meta);
        }
        return i;
    }

    static ItemStack tog(Material m, String name, boolean on, String... desc) {
        List<String> lore = new ArrayList<>(Arrays.asList(desc));
        lore.add(""); lore.add("§7Status: " + (on ? "§a● ACTIVE" : "§c● INACTIVE"));
        lore.add(on ? "§8▸ Click to disable" : "§8▸ Click to enable");
        return itemL(m, name, lore);
    }

    static ItemStack skull(String owner, String displayName, String... lore) {
        ItemStack i = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) i.getItemMeta();
        if (meta != null) {
            // Only heads the server already knows: getOfflinePlayer(name) can block the server on a web lookup
            OfflinePlayer known = Bukkit.getOfflinePlayerIfCached(owner);
            if (known != null) meta.setOwningPlayer(known);
            meta.setDisplayName(displayName); meta.setLore(Arrays.asList(lore));
            meta.addItemFlags(org.bukkit.inventory.ItemFlag.values());
            i.setItemMeta(meta);
        }
        return i;
    }

    static ItemStack glass(Material m) { return item(m, " "); }
    static ItemStack back()            { return item(Material.ARROW, "§7« Back"); }

    static void fill(Inventory inv, ItemStack g) {
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, g.clone());
    }

    static void stripe(Inventory inv, Material m, int from, int to) {
        ItemStack g = glass(m);
        for (int i = from; i <= to; i++) inv.setItem(i, g.clone());
    }
}
