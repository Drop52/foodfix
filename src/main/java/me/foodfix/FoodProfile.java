package me.foodfix;

import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.key.Key;
import org.bukkit.potion.PotionEffect;

import java.util.List;

/** Settings for one food. A null field means "keep the vanilla value". */
public class FoodProfile {
    public Integer nutrition;
    public Float saturation;
    public Boolean canAlwaysEat;
    public Float consumeSeconds;
    public ItemUseAnimation animation;
    public Key sound;
    public Boolean particles;
    /** null = keep vanilla effects, empty = remove all effects. */
    public List<PotionEffect> effects;

    /** Returns a profile where values from {@code specific} override {@code base}. */
    public static FoodProfile merge(FoodProfile base, FoodProfile specific) {
        FoodProfile r = new FoodProfile();
        FoodProfile b = base != null ? base : new FoodProfile();
        FoodProfile s = specific != null ? specific : new FoodProfile();
        r.nutrition = s.nutrition != null ? s.nutrition : b.nutrition;
        r.saturation = s.saturation != null ? s.saturation : b.saturation;
        r.canAlwaysEat = s.canAlwaysEat != null ? s.canAlwaysEat : b.canAlwaysEat;
        r.consumeSeconds = s.consumeSeconds != null ? s.consumeSeconds : b.consumeSeconds;
        r.animation = s.animation != null ? s.animation : b.animation;
        r.sound = s.sound != null ? s.sound : b.sound;
        r.particles = s.particles != null ? s.particles : b.particles;
        r.effects = s.effects != null ? s.effects : b.effects;
        return r;
    }
}
