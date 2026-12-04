package com.mcaaiexpansion.ai;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

import java.util.Map;

/**
 * What other addons' items mean, so a villager handed (or shown) one knows what it is: MCA Capitals' decrees and
 * seals, Romantic Expansion's rings, letters and bouquets, Immersive Melodies' instruments. No addon is needed: the
 * ids are only compared as text.
 */
public final class AddonItems {
    private static final Map<String, String> NOTES = Map.ofEntries(
            // MCA Capitals
            Map.entry("mcacapitals:royal_pardon", "a royal pardon from the crown: it clears someone of a crime or warrant"),
            Map.entry("mcacapitals:sealed_purse", "a sealed purse of coin from the crown"),
            Map.entry("mcacapitals:diplomatic_package", "a sealed diplomatic package sent between capitals"),
            Map.entry("mcacapitals:betrothal_decree", "a royal betrothal decree: it promises two people to marry"),
            Map.entry("mcacapitals:legitimization_decree", "a legitimization decree: it makes a child of the royal line legitimate"),
            Map.entry("mcacapitals:blank_succession_decree", "a blank succession decree: the sovereign can name an heir with it"),
            Map.entry("mcacapitals:decree_of_the_house", "a decree of the House: it founds or confirms a noble House"),
            Map.entry("mcacapitals:declaration_of_separation", "a declaration of separation: someone leaves their House to found a new one"),
            Map.entry("mcacapitals:declaration_of_abdication", "a declaration of abdication: a sovereign gives up the throne"),
            Map.entry("mcacapitals:royal_disinheritance", "a royal disinheritance: it cuts someone out of the royal succession"),
            Map.entry("mcacapitals:royal_charter", "a royal charter: the crown's grant founding or naming a capital"),
            Map.entry("mcacapitals:royal_scepter", "the royal scepter, sign of the sovereign's authority"),
            Map.entry("mcacapitals:book_of_houses", "the Book of Houses: the record of the realm's noble families"),
            Map.entry("mcacapitals:house_ledger", "a House ledger: a family's record of its members"),
            Map.entry("mcacapitals:capital_chronicle", "the capital's chronicle: the written history of the realm's events"),
            // Romantic Expansion
            Map.entry("mcaromanticexpansion:player_bouquet", "a bouquet of flowers, a romantic gesture"),
            Map.entry("mcaromanticexpansion:player_engagement_ring", "an engagement ring: someone means to marry"),
            Map.entry("mcaromanticexpansion:player_wedding_ring", "a wedding ring"),
            Map.entry("mcaromanticexpansion:love_letter", "a love letter"),
            Map.entry("mcaromanticexpansion:gift_box", "a wrapped gift box with something inside"),
            Map.entry("mcaromanticexpansion:red_veil", "a red wedding veil"),
            Map.entry("mcaromanticexpansion:golden_hairpin", "a golden hairpin, a precious keepsake"),
            Map.entry("mcaromanticexpansion:umbrella", "an umbrella, for sharing on a rainy walk"));

    /** A few words about an addon item, or "" for anything else. */
    public static String note(ItemStack s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        String id = String.valueOf(BuiltInRegistries.ITEM.getKey(s.getItem()));
        String n = NOTES.get(id);
        if (n == null) {
            if (id.startsWith("mcacapitals:") && id.endsWith("_royal_seal")) {
                n = "a royal seal, used to seal the crown's letters and decrees";
            } else if (id.startsWith("mcaromanticexpansion:rose_brooch")) {
                n = "a rose brooch, a token of affection";
            } else if (id.startsWith("mcaromanticexpansion:") && id.contains("_wedding_")) {
                n = "a wedding outfit";
            } else if (id.startsWith("immersive_melodies:")) {
                n = "a musical instrument; you can play songs on it";
            } else {
                return "";
            }
        }
        if (id.endsWith("love_letter") || id.endsWith("_chronicle")) {
            String text = writing(s);
            if (!text.isEmpty()) {
                n += "; it reads: \"" + text + "\"";
            }
        }
        return n;
    }

    /** Written words kept on the item (a letter's text), as plain text, at most 300 characters, or "". */
    private static String writing(ItemStack s) {
        String raw = com.mcaaiexpansion.V.dataKey(s);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"((?:[^\"\\\\]|\\\\.){12,})\"").matcher(raw);
        StringBuilder sb = new StringBuilder();
        while (m.find() && sb.length() < 300) {
            String part = m.group(1).replace("\\n", " ").replace("\\\"", "\"");
            if (part.matches("[a-z0-9_.:/-]+")) {
                continue; // an id, not words
            }
            sb.append(sb.length() == 0 ? "" : " ").append(part);
        }
        return sb.length() > 300 ? sb.substring(0, 300) + "..." : sb.toString();
    }

    private AddonItems() {
    }
}
