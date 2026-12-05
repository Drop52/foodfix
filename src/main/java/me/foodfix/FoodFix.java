package me.foodfix;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.key.Key;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class FoodFix extends JavaPlugin implements Listener {

    private NamespacedKey markerKey;
    private boolean globalEnabled;
    private boolean applyToCreative;
    private FoodProfile globalProfile = new FoodProfile();
    private final Map<Material, FoodProfile> foods = new EnumMap<>(Material.class);
    private int configRevision;
    private BukkitTask task;

    @Override
    public void onEnable() {
        markerKey = new NamespacedKey(this, "rev");
        saveDefaultConfig();
        loadSettings();
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        if (task != null) task.cancel();
    }

    // ------------------------------------------------------------------
    // Config
    // ------------------------------------------------------------------

    private void loadSettings() {
        reloadConfig();
        var cfg = getConfig();

        applyToCreative = cfg.getBoolean("settings.apply-to-creative", true);
        globalEnabled = cfg.getBoolean("global.enabled", true);
        globalProfile = parseProfile(cfg.getConfigurationSection("global"));

        foods.clear();
        ConfigurationSection foodsSec = cfg.getConfigurationSection("foods");
        if (foodsSec != null) {
            for (String key : foodsSec.getKeys(false)) {
                Material m = Material.matchMaterial(key);
                if (m == null || !m.isItem()) {
                    getLogger().warning("Unknown item in foods: " + key);
                    continue;
                }
                foods.put(m, parseProfile(foodsSec.getConfigurationSection(key)));
            }
        }

        // Any change in the config produces a new revision, so items get re-fixed.
        configRevision = cfg.saveToString().hashCode();

        if (task != null) task.cancel();
        long interval = Math.max(1, cfg.getInt("settings.fix-interval-ticks", 10));
        task = getServer().getScheduler().runTaskTimer(this, () -> {
            for (Player p : getServer().getOnlinePlayers()) fixInventory(p);
        }, 20L, interval);
    }

    private FoodProfile parseProfile(ConfigurationSection s) {
        FoodProfile p = new FoodProfile();
        if (s == null) return p;

        if (s.contains("nutrition")) p.nutrition = s.getInt("nutrition");
        if (s.contains("saturation")) p.saturation = (float) s.getDouble("saturation");
        if (s.contains("can-always-eat")) p.canAlwaysEat = s.getBoolean("can-always-eat");
        if (s.contains("consume-seconds")) p.consumeSeconds = (float) s.getDouble("consume-seconds");
        if (s.contains("particles")) p.particles = s.getBoolean("particles");

        if (s.contains("animation")) {
            String a = String.valueOf(s.getString("animation")).toUpperCase(Locale.ROOT);
            try {
                p.animation = ItemUseAnimation.valueOf(a);
            } catch (IllegalArgumentException e) {
                getLogger().warning("Unknown animation: " + a);
            }
        }

        if (s.contains("sound")) {
            try {
                p.sound = Key.key(String.valueOf(s.getString("sound")).toLowerCase(Locale.ROOT));
            } catch (Exception e) {
                getLogger().warning("Bad sound key: " + s.getString("sound"));
            }
        }

        if (s.contains("effects")) {
            List<PotionEffect> list = new ArrayList<>();
            for (Map<?, ?> m : s.getMapList("effects")) {
                Object t = m.get("type");
                if (t == null) continue;
                PotionEffectType type = Registry.EFFECT.get(
                        NamespacedKey.minecraft(t.toString().toLowerCase(Locale.ROOT)));
                if (type == null) {
                    getLogger().warning("Unknown effect: " + t);
                    continue;
                }
                int amp = m.get("amplifier") instanceof Number n ? n.intValue() : 0;
                double secs = m.get("seconds") instanceof Number n ? n.doubleValue() : 10;
                list.add(new PotionEffect(type, (int) Math.round(secs * 20), amp));
            }
            p.effects = list;
        }
        return p;
    }

    // ------------------------------------------------------------------
    // Applying settings to items
    // ------------------------------------------------------------------

    /** Returns true if the item was changed. */
    private boolean apply(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;

        FoodProfile specific = foods.get(item.getType());
        boolean explicit = specific != null;
        boolean edible = item.hasData(DataComponentTypes.FOOD) || item.hasData(DataComponentTypes.CONSUMABLE);

        FoodProfile p;
        if (explicit) {
            p = globalEnabled ? FoodProfile.merge(globalProfile, specific) : specific;
        } else if (globalEnabled && edible) {
            p = globalProfile;
        } else {
            return false;
        }

        Integer current = item.getItemMeta() == null ? null
                : item.getItemMeta().getPersistentDataContainer().get(markerKey, PersistentDataType.INTEGER);
        if (current != null && current == configRevision) return false;

        FoodProperties food = item.getData(DataComponentTypes.FOOD);
        Consumable cons = item.getData(DataComponentTypes.CONSUMABLE);

        item.editMeta(m -> m.getPersistentDataContainer().set(markerKey, PersistentDataType.INTEGER, configRevision));

        // --- food (hunger) ---
        FoodProperties.Builder fb = FoodProperties.food()
                .nutrition(p.nutrition != null ? p.nutrition : food != null ? food.nutrition() : 1)
                .saturation(p.saturation != null ? p.saturation : food != null ? food.saturation() : 0f)
                .canAlwaysEat(p.canAlwaysEat != null ? p.canAlwaysEat : food != null && food.canAlwaysEat());
        item.setData(DataComponentTypes.FOOD, fb.build());

        // --- consumable (time, animation, sound, effects) ---
        Consumable.Builder cb = Consumable.consumable()
                .consumeSeconds(p.consumeSeconds != null ? p.consumeSeconds : cons != null ? cons.consumeSeconds() : 1.6f)
                .animation(p.animation != null ? p.animation : cons != null ? cons.animation() : ItemUseAnimation.EAT)
                .sound(p.sound != null ? p.sound : cons != null ? cons.sound() : Key.key("entity.generic.eat"))
                .hasConsumeParticles(p.particles != null ? p.particles : cons == null || cons.hasConsumeParticles());

        if (p.effects != null) {
            if (!p.effects.isEmpty()) cb.addEffect(ConsumeEffect.applyStatusEffects(p.effects, 1.0f));
        } else if (cons != null) {
            for (ConsumeEffect e : cons.consumeEffects()) cb.addEffect(e);
        }
        item.setData(DataComponentTypes.CONSUMABLE, cb.build());
        return true;
    }

    private void fixInventory(Player player) {
        if (!applyToCreative && player.getGameMode() == GameMode.CREATIVE) return;
        PlayerInventory inv = player.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it != null && apply(it)) inv.setItem(i, it);
        }
    }

    private void fixLater(Player player) {
        getServer().getScheduler().runTask(this, () -> fixInventory(player));
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        fixLater(e.getPlayer());
    }

    @EventHandler
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p) fixLater(p);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p) fixLater(p);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player p) fixLater(p);
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        fixLater(e.getPlayer());
    }

    /** Fix the item in hand right before the player starts eating. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getItem() == null) return;
        Player p = e.getPlayer();
        if (!applyToCreative && p.getGameMode() == GameMode.CREATIVE) return;
        ItemStack hand = e.getItem();
        if (apply(hand)) {
            if (e.getHand() == org.bukkit.inventory.EquipmentSlot.OFF_HAND) {
                p.getInventory().setItemInOffHand(hand);
            } else {
                p.getInventory().setItemInMainHand(hand);
            }
        }
    }

    // ------------------------------------------------------------------
    // Command
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage("/foodfix <reload|info>");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload" -> {
                loadSettings();
                sender.sendMessage("FoodFix: config reloaded.");
            }
            case "info" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("Players only.");
                    return true;
                }
                ItemStack it = p.getInventory().getItemInMainHand();
                FoodProperties f = it.getData(DataComponentTypes.FOOD);
                Consumable c = it.getData(DataComponentTypes.CONSUMABLE);
                if (f == null && c == null) {
                    sender.sendMessage("Hold a food item.");
                    return true;
                }
                sender.sendMessage("Item: " + it.getType());
                if (f != null) {
                    sender.sendMessage("nutrition=" + f.nutrition()
                            + " saturation=" + f.saturation()
                            + " can-always-eat=" + f.canAlwaysEat());
                }
                if (c != null) {
                    sender.sendMessage("consume-seconds=" + c.consumeSeconds()
                            + " animation=" + c.animation()
                            + " effects=" + c.consumeEffects().size());
                }
            }
            default -> sender.sendMessage("/foodfix <reload|info>");
        }
        return true;
    }
}
