package com.orderdesk.menu;

import com.orderdesk.db.Json;
import com.orderdesk.staff.Staff;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads a ready-made menu into an empty shop: an Indian takeaway with stations, spice and protein choices, aliases
 * and allergens. Useful for trying Order Desk, and as the base for the phone assistant's tests.
 */
@Component
public class SampleMenu {
    static final String RESOURCE = "menu/sample-indian-takeaway.json";

    record Mod(String name, Long price, List<String> allergens, List<String> aliases) {}

    record Group(String key, String name, int min, int max, List<Mod> modifiers) {}

    record Item(String name, String description, long price, int prep, String station, List<String> allergens,
                List<String> tags, List<String> aliases, List<String> groups, Integer from, Integer until) {}

    record Category(String name, List<Item> items) {}

    record Sample(List<String> stations, List<Group> groups, List<Category> categories) {}

    private final MenuService menu;
    private final MenuRepository repo;

    public SampleMenu(MenuService menu, MenuRepository repo) {
        this.menu = menu;
        this.repo = repo;
    }

    @Transactional
    public int load(Staff s) {
        if (!menu.empty(s.locationId())) {
            throw new IllegalArgumentException("The sample menu only loads into an empty menu.");
        }
        Sample sample;
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            sample = Json.MAPPER.readValue(in, Sample.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String loc = s.locationId();
        Map<String, String> stations = new HashMap<>();
        for (int i = 0; i < sample.stations().size(); i++) {
            stations.put(sample.stations().get(i), repo.createStation(loc, sample.stations().get(i), i));
        }
        Map<String, String> groups = new HashMap<>();
        for (int i = 0; i < sample.groups().size(); i++) {
            Group g = sample.groups().get(i);
            String id = repo.createGroup(loc, g.name(), g.min(), g.max(), i);
            groups.put(g.key(), id);
            for (int j = 0; j < g.modifiers().size(); j++) {
                Mod m = g.modifiers().get(j);
                repo.createModifier(loc, id, new MenuService.ModifierInput(null, m.name(), m.price() == null ? 0 : m.price(),
                        or(m.allergens()), or(m.aliases()), true), j);
            }
        }
        int sort = 0;
        int items = 0;
        for (int c = 0; c < sample.categories().size(); c++) {
            Category cat = sample.categories().get(c);
            String catId = repo.createCategory(loc, cat.name(), c);
            for (Item it : cat.items()) {
                repo.createItem(loc, new MenuService.ItemInput(catId, it.name(), it.description(), it.price(), it.prep(),
                        stations.get(it.station()), or(it.allergens()), or(it.tags()), or(it.aliases()), true, it.from(), it.until(),
                        sort, or(it.groups()).stream().map(groups::get).toList()), sort++);
                items++;
            }
        }
        menu.changed(s, "menu.sample.load", items + " items");
        return items;
    }

    /**
     * The sample menu as a {@link Menu}, without a database, for tests and the phone assistant's evaluation. Ids are
     * made from names, such as "itm-chicken-tikka", so test cases can name items.
     */
    public static Menu inMemory() {
        Sample sample;
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            sample = Json.MAPPER.readValue(in, Sample.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<Menu.Station> stations = new java.util.ArrayList<>();
        for (int i = 0; i < sample.stations().size(); i++) {
            stations.add(new Menu.Station(slug("stn", sample.stations().get(i)), sample.stations().get(i), i));
        }
        List<Menu.ModifierGroup> groups = new java.util.ArrayList<>();
        Map<String, String> groupIds = new HashMap<>();
        for (int i = 0; i < sample.groups().size(); i++) {
            Group g = sample.groups().get(i);
            String gid = slug("grp", g.key());
            groupIds.put(g.key(), gid);
            List<Menu.Modifier> mods = new java.util.ArrayList<>();
            for (int j = 0; j < g.modifiers().size(); j++) {
                Mod m = g.modifiers().get(j);
                mods.add(new Menu.Modifier(slug("mod", g.key() + " " + m.name()), gid, m.name(), m.price() == null ? 0 : m.price(),
                        or(m.allergens()), or(m.aliases()), true, j));
            }
            groups.add(new Menu.ModifierGroup(gid, g.name(), g.min(), g.max(), i, mods));
        }
        List<Menu.Category> cats = new java.util.ArrayList<>();
        List<Menu.Item> items = new java.util.ArrayList<>();
        int sort = 0;
        for (int c = 0; c < sample.categories().size(); c++) {
            Category cat = sample.categories().get(c);
            String cid = slug("cat", cat.name());
            cats.add(new Menu.Category(cid, cat.name(), c));
            for (Item it : cat.items()) {
                items.add(new Menu.Item(slug("itm", it.name()), cid, it.name(), it.description(), it.price(), it.prep(),
                        slug("stn", it.station()), or(it.allergens()), or(it.tags()), or(it.aliases()), true, it.from(), it.until(),
                        sort++, or(it.groups()).stream().map(groupIds::get).toList()));
            }
        }
        return new Menu(stations, cats, items, groups);
    }

    public static String slug(String prefix, String name) {
        return prefix + "-" + name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    private static List<String> or(List<String> l) {
        return l == null ? List.of() : l;
    }
}
