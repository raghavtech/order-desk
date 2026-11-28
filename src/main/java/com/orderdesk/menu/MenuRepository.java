package com.orderdesk.menu;

import com.orderdesk.db.Ids;
import com.orderdesk.db.Json;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class MenuRepository {
    private final JdbcClient db;

    public MenuRepository(JdbcClient db) {
        this.db = db;
    }

    record ItemRow(String id, String categoryId, String name, String description, long priceCents, int prepMinutes,
                   String stationId, String allergens, String tags, String aliases, boolean available,
                   Integer availableFrom, Integer availableUntil, int sort) {}

    record ModifierRow(String id, String groupId, String name, long priceDeltaCents, String allergens, String aliases,
                       boolean available, int sort) {}

    record GroupRow(String id, String name, int minChoices, int maxChoices, int sort) {}

    record Link(String itemId, String groupId) {}

    public Menu load(String locationId) {
        var stations = db.sql("SELECT id, name, sort FROM station WHERE location_id = ? AND archived = FALSE ORDER BY sort, name")
                .param(locationId).query(Menu.Station.class).list();
        var categories = db.sql("SELECT id, name, sort FROM menu_category WHERE location_id = ? AND archived = FALSE ORDER BY sort, name")
                .param(locationId).query(Menu.Category.class).list();
        var links = db.sql("""
                SELECT l.item_id, l.group_id FROM menu_item_group l JOIN modifier_group g ON g.id = l.group_id
                WHERE g.location_id = ? AND g.archived = FALSE ORDER BY l.item_id, l.sort""")
                .param(locationId).query(Link.class).list();
        Map<String, List<String>> groupsOf = new HashMap<>();
        links.forEach(l -> groupsOf.computeIfAbsent(l.itemId(), k -> new ArrayList<>()).add(l.groupId()));
        var items = db.sql("""
                SELECT id, category_id, name, description, price_cents, prep_minutes, station_id, allergens, tags, aliases,
                       available, available_from, available_until, sort
                FROM menu_item WHERE location_id = ? AND archived = FALSE ORDER BY sort, name""")
                .param(locationId).query(ItemRow.class).list().stream()
                .map(r -> new Menu.Item(r.id(), r.categoryId(), r.name(), r.description(), r.priceCents(), r.prepMinutes(),
                        r.stationId(), Json.strings(r.allergens()), Json.strings(r.tags()), Json.strings(r.aliases()),
                        r.available(), r.availableFrom(), r.availableUntil(), r.sort(),
                        List.copyOf(groupsOf.getOrDefault(r.id(), List.of()))))
                .toList();
        Map<String, List<Menu.Modifier>> mods = new HashMap<>();
        db.sql("""
                SELECT id, group_id, name, price_delta_cents, allergens, aliases, available, sort
                FROM modifier WHERE location_id = ? AND archived = FALSE ORDER BY sort, name""")
                .param(locationId).query(ModifierRow.class).list()
                .forEach(r -> mods.computeIfAbsent(r.groupId(), k -> new ArrayList<>()).add(new Menu.Modifier(r.id(), r.groupId(),
                        r.name(), r.priceDeltaCents(), Json.strings(r.allergens()), Json.strings(r.aliases()), r.available(), r.sort())));
        var groups = db.sql("SELECT id, name, min_choices, max_choices, sort FROM modifier_group WHERE location_id = ? AND archived = FALSE ORDER BY sort, name")
                .param(locationId).query(GroupRow.class).list().stream()
                .map(g -> new Menu.ModifierGroup(g.id(), g.name(), g.minChoices(), g.maxChoices(), g.sort(),
                        List.copyOf(mods.getOrDefault(g.id(), List.of()))))
                .toList();
        return new Menu(stations, categories, items, groups);
    }

    // Stations

    public String createStation(String locationId, String name, int sort) {
        String id = Ids.next("stn");
        db.sql("INSERT INTO station (id, location_id, name, sort, archived) VALUES (?, ?, ?, ?, FALSE)")
                .params(id, locationId, name, sort).update();
        return id;
    }

    public int updateStation(String locationId, String id, String name, int sort) {
        return db.sql("UPDATE station SET name = ?, sort = ? WHERE id = ? AND location_id = ? AND archived = FALSE")
                .params(name, sort, id, locationId).update();
    }

    public int archiveStation(String locationId, String id) {
        db.sql("UPDATE menu_item SET station_id = NULL WHERE station_id = ? AND location_id = ?").params(id, locationId).update();
        return db.sql("UPDATE station SET archived = TRUE WHERE id = ? AND location_id = ?").params(id, locationId).update();
    }

    // Categories

    public String createCategory(String locationId, String name, int sort) {
        String id = Ids.next("cat");
        db.sql("INSERT INTO menu_category (id, location_id, name, sort, archived) VALUES (?, ?, ?, ?, FALSE)")
                .params(id, locationId, name, sort).update();
        return id;
    }

    public int updateCategory(String locationId, String id, String name, int sort) {
        return db.sql("UPDATE menu_category SET name = ?, sort = ? WHERE id = ? AND location_id = ? AND archived = FALSE")
                .params(name, sort, id, locationId).update();
    }

    public long liveItemsIn(String categoryId) {
        return db.sql("SELECT COUNT(*) FROM menu_item WHERE category_id = ? AND archived = FALSE").param(categoryId).query(Long.class).single();
    }

    public int archiveCategory(String locationId, String id) {
        return db.sql("UPDATE menu_category SET archived = TRUE WHERE id = ? AND location_id = ?").params(id, locationId).update();
    }

    // Items

    public String createItem(String locationId, MenuService.ItemInput in, int sort) {
        String id = Ids.next("itm");
        db.sql("""
                INSERT INTO menu_item (id, location_id, category_id, name, description, price_cents, prep_minutes, station_id,
                    allergens, tags, aliases, available, available_from, available_until, sort, archived, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, FALSE, ?)""")
                .params(id, locationId, in.categoryId(), in.name(), in.description(), in.priceCents(), in.prepMinutes(),
                        in.stationId(), Json.write(in.allergens()), Json.write(in.tags()), Json.write(in.aliases()),
                        in.available(), in.availableFrom(), in.availableUntil(), sort, System.currentTimeMillis())
                .update();
        setGroups(id, in.groupIds());
        return id;
    }

    public int updateItem(String locationId, String id, MenuService.ItemInput in, int sort) {
        int n = db.sql("""
                UPDATE menu_item SET category_id = ?, name = ?, description = ?, price_cents = ?, prep_minutes = ?, station_id = ?,
                    allergens = ?, tags = ?, aliases = ?, available = ?, available_from = ?, available_until = ?, sort = ?, updated_at = ?
                WHERE id = ? AND location_id = ? AND archived = FALSE""")
                .params(in.categoryId(), in.name(), in.description(), in.priceCents(), in.prepMinutes(), in.stationId(),
                        Json.write(in.allergens()), Json.write(in.tags()), Json.write(in.aliases()), in.available(),
                        in.availableFrom(), in.availableUntil(), sort, System.currentTimeMillis(), id, locationId)
                .update();
        if (n > 0) {
            setGroups(id, in.groupIds());
        }
        return n;
    }

    private void setGroups(String itemId, List<String> groupIds) {
        db.sql("DELETE FROM menu_item_group WHERE item_id = ?").param(itemId).update();
        for (int i = 0; i < groupIds.size(); i++) {
            db.sql("INSERT INTO menu_item_group (item_id, group_id, sort) VALUES (?, ?, ?)").params(itemId, groupIds.get(i), i).update();
        }
    }

    public int setItemAvailable(String locationId, String id, boolean available) {
        return db.sql("UPDATE menu_item SET available = ?, updated_at = ? WHERE id = ? AND location_id = ? AND archived = FALSE")
                .params(available, System.currentTimeMillis(), id, locationId).update();
    }

    public int archiveItem(String locationId, String id) {
        return db.sql("UPDATE menu_item SET archived = TRUE, updated_at = ? WHERE id = ? AND location_id = ?")
                .params(System.currentTimeMillis(), id, locationId).update();
    }

    public int nextSort(String table, String locationId) {
        // The table name is one of a fixed few, never from a request.
        return db.sql("SELECT COALESCE(MAX(sort), -1) + 1 FROM " + table + " WHERE location_id = ?").param(locationId).query(Integer.class).single();
    }

    // Modifier groups

    public String createGroup(String locationId, String name, int min, int max, int sort) {
        String id = Ids.next("mgp");
        db.sql("INSERT INTO modifier_group (id, location_id, name, min_choices, max_choices, sort, archived) VALUES (?, ?, ?, ?, ?, ?, FALSE)")
                .params(id, locationId, name, min, max, sort).update();
        return id;
    }

    public int updateGroup(String locationId, String id, String name, int min, int max) {
        return db.sql("UPDATE modifier_group SET name = ?, min_choices = ?, max_choices = ? WHERE id = ? AND location_id = ? AND archived = FALSE")
                .params(name, min, max, id, locationId).update();
    }

    public int archiveGroup(String locationId, String id) {
        db.sql("DELETE FROM menu_item_group WHERE group_id = ?").param(id).update();
        return db.sql("UPDATE modifier_group SET archived = TRUE WHERE id = ? AND location_id = ?").params(id, locationId).update();
    }

    public List<String> modifierIds(String groupId) {
        return db.sql("SELECT id FROM modifier WHERE group_id = ? AND archived = FALSE").param(groupId).query(String.class).list();
    }

    public String createModifier(String locationId, String groupId, MenuService.ModifierInput m, int sort) {
        String id = Ids.next("mod");
        db.sql("""
                INSERT INTO modifier (id, location_id, group_id, name, price_delta_cents, allergens, aliases, available, sort, archived)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, FALSE)""")
                .params(id, locationId, groupId, m.name(), m.priceDeltaCents(), Json.write(m.allergens()), Json.write(m.aliases()),
                        m.available(), sort).update();
        return id;
    }

    public void updateModifier(String groupId, MenuService.ModifierInput m, int sort) {
        db.sql("""
                UPDATE modifier SET name = ?, price_delta_cents = ?, allergens = ?, aliases = ?, available = ?, sort = ?
                WHERE id = ? AND group_id = ?""")
                .params(m.name(), m.priceDeltaCents(), Json.write(m.allergens()), Json.write(m.aliases()), m.available(), sort,
                        m.id(), groupId).update();
    }

    public void archiveModifier(String id) {
        db.sql("UPDATE modifier SET archived = TRUE WHERE id = ?").param(id).update();
    }

    public int setModifierAvailable(String locationId, String id, boolean available) {
        return db.sql("UPDATE modifier SET available = ? WHERE id = ? AND location_id = ? AND archived = FALSE")
                .params(available, id, locationId).update();
    }

    public boolean empty(String locationId) {
        return db.sql("SELECT COUNT(*) FROM menu_item WHERE location_id = ? AND archived = FALSE").param(locationId)
                .query(Long.class).single() == 0;
    }
}
