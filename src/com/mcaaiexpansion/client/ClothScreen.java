package com.mcaaiexpansion.client;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.mcaaiexpansion.ClientConfig;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.ConfigLayout;
import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The settings screen when Cloth Config is installed (NeoForge: Mods -> Config; Fabric: Mod Menu). Built from the
 * config specs themselves, so every setting shows up: one tab per section, the everyday settings first, the rest in a
 * folded "Advanced" group (ConfigLayout). Without Cloth Config the loader's own screen is used instead.
 * Only loaded when Cloth Config is present.
 */
public final class ClothScreen {
    private static final String KEY = "mca_ai_expansion.configuration.";

    public static Screen create(Screen parent) {
        ConfigBuilder builder = ConfigBuilder.create().setParentScreen(parent).setTitle(Component.translatable(KEY + "title"));
        ConfigEntryBuilder eb = builder.entryBuilder();
        addSpec(builder, eb, Config.SPEC, false);
        addSpec(builder, eb, ClientConfig.SPEC, true);
        builder.setSavingRunnable(() -> {
            if (Config.SPEC.isLoaded()) {
                Config.SPEC.save();
            }
            if (ClientConfig.SPEC.isLoaded()) {
                ClientConfig.SPEC.save();
            }
        });
        return builder.build();
    }

    private static void addSpec(ConfigBuilder builder, ConfigEntryBuilder eb, ModConfigSpec spec, boolean client) {
        if (!spec.isLoaded()) {
            return;
        }
        for (Map.Entry<String, Object> section : spec.getValues().valueMap().entrySet()) {
            if (!(section.getValue() instanceof UnmodifiableConfig values)) {
                continue;
            }
            String name = section.getKey();
            Component title = client
                    ? Component.translatable(KEY + "client").append(": ").append(label(name))
                    : label(name);
            ConfigCategory cat = builder.getOrCreateCategory(title);
            String about = spec.getLevelComment(List.of(name));
            if (about != null && !about.isBlank()) {
                cat.addEntry(eb.startTextDescription(Component.literal(about).withStyle(net.minecraft.ChatFormatting.GRAY)).build());
            }
            if (!client) {
                cat.addEntry(eb.startTextDescription(Component.translatable(KEY + "serverNote").withStyle(net.minecraft.ChatFormatting.DARK_GRAY)).build());
            }
            List<AbstractConfigListEntry> advanced = new ArrayList<>();
            for (Object o : values.valueMap().values()) {
                if (!(o instanceof ModConfigSpec.ConfigValue<?> cv)) {
                    continue;
                }
                AbstractConfigListEntry<?> entry = entry(eb, cv);
                if (entry == null) {
                    continue;
                }
                if (ConfigLayout.everyday(String.join(".", cv.getPath()))) {
                    cat.addEntry(entry);
                } else {
                    advanced.add(entry);
                }
            }
            if (!advanced.isEmpty()) {
                cat.addEntry(eb.startSubCategory(Component.translatable(KEY + "advanced", advanced.size()), advanced).setExpanded(false).build());
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static AbstractConfigListEntry<?> entry(ConfigEntryBuilder eb, ModConfigSpec.ConfigValue<?> cv) {
        String key = cv.getPath().get(cv.getPath().size() - 1);
        //#if MC>=12100
        ModConfigSpec.ValueSpec vs = cv.getSpec();
        //#else
        //$$ Object found = com.mcaaiexpansion.Config.SPEC.getSpec().get(cv.getPath());
        //$$ if (!(found instanceof ModConfigSpec.ValueSpec)) {
        //$$     found = com.mcaaiexpansion.ClientConfig.SPEC.getSpec().get(cv.getPath());
        //$$ }
        //$$ ModConfigSpec.ValueSpec vs = found instanceof ModConfigSpec.ValueSpec x ? x : null;
        //#endif
        Component name = label(key);
        Component[] tip = vs != null && vs.getComment() != null && !vs.getComment().isBlank()
                ? new Component[] {Component.literal(vs.getComment())} : new Component[0];
        Object value = cv.get();
        Object def = cv.getDefault();
        //#if MC>=12100
        ModConfigSpec.Range<?> range = vs == null ? null : vs.getRange();
        //#else
        //$$ Range120 range = vs == null ? null : Range120.of(vs);
        //#endif
        if (value instanceof Boolean b) {
            var c = (ModConfigSpec.ConfigValue<Boolean>) cv;
            return eb.startBooleanToggle(name, b).setDefaultValue((Boolean) def).setTooltip(tip).setSaveConsumer(c::set).build();
        }
        if (value instanceof Integer i) {
            var c = (ModConfigSpec.ConfigValue<Integer>) cv;
            var f = eb.startIntField(name, i).setDefaultValue((Integer) def).setTooltip(tip).setSaveConsumer(c::set);
            if (range != null) {
                f.setMin((Integer) range.getMin()).setMax((Integer) range.getMax());
            }
            return f.build();
        }
        if (value instanceof Long l) {
            var c = (ModConfigSpec.ConfigValue<Long>) cv;
            var f = eb.startLongField(name, l).setDefaultValue((Long) def).setTooltip(tip).setSaveConsumer(c::set);
            if (range != null) {
                f.setMin((Long) range.getMin()).setMax((Long) range.getMax());
            }
            return f.build();
        }
        if (value instanceof Double d) {
            var c = (ModConfigSpec.ConfigValue<Double>) cv;
            var f = eb.startDoubleField(name, d).setDefaultValue((Double) def).setTooltip(tip).setSaveConsumer(c::set);
            if (range != null) {
                f.setMin((Double) range.getMin()).setMax((Double) range.getMax());
            }
            return f.build();
        }
        if (value instanceof String s) {
            var c = (ModConfigSpec.ConfigValue<String>) cv;
            return eb.startStrField(name, s).setDefaultValue((String) def).setTooltip(tip).setSaveConsumer(c::set).build();
        }
        if (value instanceof Enum<?> e) {
            var c = (ModConfigSpec.ConfigValue) cv;
            return eb.startEnumSelector(name, (Class) e.getDeclaringClass(), e).setDefaultValue((Enum) def).setTooltip(tip)
                    .setSaveConsumer(v -> c.set(v)).build();
        }
        if (value instanceof List<?> list) {
            if (list.stream().allMatch(x -> x instanceof Double) && ((List<?>) def).stream().allMatch(x -> x instanceof Double)) {
                var c = (ModConfigSpec.ConfigValue<List<Double>>) cv;
                return eb.startDoubleList(name, new ArrayList<>((List<Double>) list)).setDefaultValue((List<Double>) def).setTooltip(tip)
                        .setSaveConsumer(v -> c.set(new ArrayList<>(v))).build();
            }
            if (list.stream().allMatch(x -> x instanceof String)) {
                var c = (ModConfigSpec.ConfigValue<List<String>>) cv;
                return eb.startStrList(name, new ArrayList<>((List<String>) list)).setDefaultValue((List<String>) def).setTooltip(tip)
                        .setSaveConsumer(v -> c.set(new ArrayList<>(v))).build();
            }
        }
        return null; // a kind of value this screen doesn't edit: it stays as it is in the file
    }

    private static Component label(String key) {
        String k = KEY + key;
        if (I18n.exists(k)) {
            return Component.translatable(k);
        }
        // "heartsMaxStep" -> "Hearts max step"
        String words = key.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT);
        return Component.literal(Character.toUpperCase(words.charAt(0)) + words.substring(1));
    }

    private ClothScreen() {
    }

    //#if MC<12100
    //$$ /** Forge 1.20.1 keeps ValueSpec's range class private: its min and max, read by reflection (null without a range). */
    //$$ private static final class Range120 {
    //$$     private final Object min, max;
    //$$
    //$$     private Range120(Object min, Object max) {
    //$$         this.min = min;
    //$$         this.max = max;
    //$$     }
    //$$
    //$$     Object getMin() {
    //$$         return min;
    //$$     }
    //$$
    //$$     Object getMax() {
    //$$         return max;
    //$$     }
    //$$
    //$$     static Range120 of(ModConfigSpec.ValueSpec vs) {
    //$$         try {
    //$$             java.lang.reflect.Method m = ModConfigSpec.ValueSpec.class.getDeclaredMethod("getRange");
    //$$             m.setAccessible(true);
    //$$             Object r = m.invoke(vs);
    //$$             if (r == null) {
    //$$                 return null;
    //$$             }
    //$$             java.lang.reflect.Method min = r.getClass().getDeclaredMethod("getMin");
    //$$             java.lang.reflect.Method max = r.getClass().getDeclaredMethod("getMax");
    //$$             min.setAccessible(true);
    //$$             max.setAccessible(true);
    //$$             return new Range120(min.invoke(r), max.invoke(r));
    //$$         } catch (ReflectiveOperationException e) {
    //$$             return null;
    //$$         }
    //$$     }
    //$$ }
    //#endif
}
