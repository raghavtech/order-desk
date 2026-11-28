package com.orderdesk.menu;

import com.orderdesk.db.Audit;
import com.orderdesk.events.EventHub;
import com.orderdesk.staff.Staff;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The menu: reads come from an in-memory copy, which every change drops. Each change tells the screens, so an
 * item 86'd at the counter disappears from order entry, and later from the phone assistant, at once.
 */
@Service
public class MenuService {
    public static final Set<String> TAGS = Set.of("vegetarian", "vegan", "spicy", "gluten_free", "halal", "popular", "house_special");
    private static final int MAX_ALIASES = 20;

    private final MenuRepository repo;
    private final EventHub events;
    private final Audit audit;
    private final Map<String, Menu> cache = new ConcurrentHashMap<>();

    public MenuService(MenuRepository repo, EventHub events, Audit audit) {
        this.repo = repo;
        this.events = events;
        this.audit = audit;
    }

    public Menu get(String locationId) {
        return cache.computeIfAbsent(locationId, repo::load);
    }

    public record ItemInput(String categoryId, String name, String description, long priceCents, int prepMinutes,
                            String stationId, List<String> allergens, List<String> tags, List<String> aliases,
                            boolean available, Integer availableFrom, Integer availableUntil, Integer sort,
                            List<String> groupIds) {}

    public record ModifierInput(String id, String name, long priceDeltaCents, List<String> allergens, List<String> aliases,
                                boolean available) {}

    public record GroupInput(String name, int minChoices, int maxChoices, List<ModifierInput> modifiers) {}

    // Stations

    @Transactional
    public String createStation(Staff s, String name) {
        String id = repo.createStation(s.locationId(), name(name, 80, "station"), repo.nextSort("station", s.locationId()));
        changed(s, "menu.station.create", name);
        return id;
    }

    @Transactional
    public void updateStation(Staff s, String id, String name, int sort) {
        found(repo.updateStation(s.locationId(), id, name(name, 80, "station"), sort));
        changed(s, "menu.station.update", name);
    }

    @Transactional
    public void archiveStation(Staff s, String id) {
        found(repo.archiveStation(s.locationId(), id));
        changed(s, "menu.station.archive", id);
    }

    // Categories

    @Transactional
    public String createCategory(Staff s, String name) {
        String id = repo.createCategory(s.locationId(), name(name, 120, "category"), repo.nextSort("menu_category", s.locationId()));
        changed(s, "menu.category.create", name);
        return id;
    }

    @Transactional
    public void updateCategory(Staff s, String id, String name, int sort) {
        found(repo.updateCategory(s.locationId(), id, name(name, 120, "category"), sort));
        changed(s, "menu.category.update", name);
    }

    @Transactional
    public void archiveCategory(Staff s, String id) {
        if (repo.liveItemsIn(id) > 0) {
            throw new IllegalArgumentException("Move or delete the items in this category first.");
        }
        found(repo.archiveCategory(s.locationId(), id));
        changed(s, "menu.category.archive", id);
    }

    // Items

    @Transactional
    public String createItem(Staff s, ItemInput in) {
        ItemInput clean = check(s.locationId(), in);
        int sort = in.sort() != null ? in.sort() : repo.nextSort("menu_item", s.locationId());
        String id = repo.createItem(s.locationId(), clean, sort);
        changed(s, "menu.item.create", clean.name());
        return id;
    }

    @Transactional
    public void updateItem(Staff s, String id, ItemInput in) {
        ItemInput clean = check(s.locationId(), in);
        Menu.Item old = get(s.locationId()).itemsById().get(id);
        if (old == null) {
            throw notFound();
        }
        found(repo.updateItem(s.locationId(), id, clean, in.sort() != null ? in.sort() : old.sort()));
        changed(s, "menu.item.update", clean.name());
    }

    @Transactional
    public void archiveItem(Staff s, String id) {
        found(repo.archiveItem(s.locationId(), id));
        changed(s, "menu.item.archive", id);
    }

    /** 86 an item, or put it back. Receptionists can do this as well as the owner. */
    @Transactional
    public void setItemAvailable(Staff s, String id, boolean available) {
        Menu.Item item = get(s.locationId()).itemsById().get(id);
        if (item == null) {
            throw notFound();
        }
        found(repo.setItemAvailable(s.locationId(), id, available));
        changed(s, available ? "menu.item.back" : "menu.item.86", item.name());
    }

    @Transactional
    public void setModifierAvailable(Staff s, String id, boolean available) {
        found(repo.setModifierAvailable(s.locationId(), id, available));
        changed(s, available ? "menu.modifier.back" : "menu.modifier.86", id);
    }

    // Modifier groups

    @Transactional
    public String createGroup(Staff s, GroupInput in) {
        GroupInput g = check(in);
        String id = repo.createGroup(s.locationId(), g.name(), g.minChoices(), g.maxChoices(), repo.nextSort("modifier_group", s.locationId()));
        saveModifiers(s.locationId(), id, g.modifiers());
        changed(s, "menu.group.create", g.name());
        return id;
    }

    @Transactional
    public void updateGroup(Staff s, String id, GroupInput in) {
        GroupInput g = check(in);
        found(repo.updateGroup(s.locationId(), id, g.name(), g.minChoices(), g.maxChoices()));
        saveModifiers(s.locationId(), id, g.modifiers());
        changed(s, "menu.group.update", g.name());
    }

    @Transactional
    public void archiveGroup(Staff s, String id) {
        found(repo.archiveGroup(s.locationId(), id));
        changed(s, "menu.group.archive", id);
    }

    /** Updates modifiers that have an id, adds those without, and archives the ones no longer listed. */
    private void saveModifiers(String locationId, String groupId, List<ModifierInput> mods) {
        Set<String> existing = new HashSet<>(repo.modifierIds(groupId));
        Set<String> kept = new HashSet<>();
        for (int i = 0; i < mods.size(); i++) {
            ModifierInput m = mods.get(i);
            if (m.id() != null && existing.contains(m.id())) {
                repo.updateModifier(groupId, m, i);
                kept.add(m.id());
            } else {
                repo.createModifier(locationId, groupId, m, i);
            }
        }
        existing.stream().filter(id -> !kept.contains(id)).forEach(repo::archiveModifier);
    }

    public boolean empty(String locationId) {
        return repo.empty(locationId);
    }

    /** Drops the cached menu and tells the screens, once the change is committed. */
    void changed(Staff s, String action, String subject) {
        String loc = s.locationId();
        cache.remove(loc);
        if (action != null) {
            audit.log(loc, s.id(), action, subject, null);
        }
        Runnable after = () -> {
            cache.remove(loc);
            events.publish(loc, "menu", Map.of("action", action == null ? "changed" : action));
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    after.run();
                }
            });
        } else {
            after.run();
        }
    }

    // Validation

    private ItemInput check(String locationId, ItemInput in) {
        Menu menu = get(locationId);
        if (menu.categories().stream().noneMatch(c -> c.id().equals(in.categoryId()))) {
            throw new IllegalArgumentException("Choose a category.");
        }
        if (in.stationId() != null && !in.stationId().isBlank() && menu.stations().stream().noneMatch(st -> st.id().equals(in.stationId()))) {
            throw new IllegalArgumentException("That station doesn't exist.");
        }
        if (in.priceCents() < 0 || in.priceCents() > 1_000_000) {
            throw new IllegalArgumentException("Prices are between 0 and 10,000.");
        }
        if (in.prepMinutes() < 0 || in.prepMinutes() > 240) {
            throw new IllegalArgumentException("Prep time is between 0 and 240 minutes.");
        }
        List<String> allergens = list(in.allergens());
        Allergens.check(allergens);
        List<String> tags = list(in.tags());
        for (String t : tags) {
            if (!TAGS.contains(t)) {
                throw new IllegalArgumentException("\"" + t + "\" isn't a known tag.");
            }
        }
        Integer from = in.availableFrom();
        Integer until = in.availableUntil();
        if ((from == null) != (until == null)) {
            throw new IllegalArgumentException("Give both a start and an end time, or neither.");
        }
        if (from != null && (from < 0 || from >= 1440 || until < 0 || until > 1440 || from.equals(until))) {
            throw new IllegalArgumentException("Serving hours must be two different times of day.");
        }
        Set<String> groups = new LinkedHashSet<>(list(in.groupIds()));
        var known = menu.groupsById();
        for (String g : groups) {
            if (!known.containsKey(g)) {
                throw new IllegalArgumentException("A modifier group on this item doesn't exist.");
            }
        }
        String station = in.stationId() == null || in.stationId().isBlank() ? null : in.stationId();
        return new ItemInput(in.categoryId(), name(in.name(), 160, "item"), text(in.description(), 1000), in.priceCents(),
                in.prepMinutes(), station, allergens, tags, aliases(in.aliases()), in.available(), from, until, in.sort(),
                List.copyOf(groups));
    }

    private static GroupInput check(GroupInput in) {
        String name = name(in.name(), 120, "modifier group");
        List<ModifierInput> mods = in.modifiers() == null ? List.of() : in.modifiers();
        if (mods.isEmpty()) {
            throw new IllegalArgumentException("A modifier group needs at least one choice.");
        }
        if (in.minChoices() < 0 || in.maxChoices() < 1 || in.minChoices() > in.maxChoices()) {
            throw new IllegalArgumentException("Choices: the minimum can't be more than the maximum, and the maximum is at least 1.");
        }
        if (in.minChoices() > mods.size()) {
            throw new IllegalArgumentException("The group requires more choices than it offers.");
        }
        List<ModifierInput> clean = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (ModifierInput m : mods) {
            String n = name(m.name(), 120, "choice");
            if (!names.add(n.toLowerCase())) {
                throw new IllegalArgumentException("Two choices are both called \"" + n + "\".");
            }
            if (Math.abs(m.priceDeltaCents()) > 100_000) {
                throw new IllegalArgumentException("Price changes are up to 1,000 either way.");
            }
            List<String> allergens = list(m.allergens());
            Allergens.check(allergens);
            clean.add(new ModifierInput(m.id(), n, m.priceDeltaCents(), allergens, aliases(m.aliases()), m.available()));
        }
        return new GroupInput(name, in.minChoices(), Math.min(in.maxChoices(), mods.size()), clean);
    }

    static String name(String raw, int max, String what) {
        String n = raw == null ? "" : raw.trim();
        if (n.isEmpty() || n.length() > max) {
            throw new IllegalArgumentException("Give the " + what + " a name, up to " + max + " characters.");
        }
        return n;
    }

    private static String text(String raw, int max) {
        String t = raw == null ? "" : raw.trim();
        if (t.length() > max) {
            throw new IllegalArgumentException("Descriptions are up to " + max + " characters.");
        }
        return t;
    }

    private static List<String> list(List<String> raw) {
        return raw == null ? List.of() : raw.stream().map(String::trim).filter(x -> !x.isEmpty()).distinct().toList();
    }

    private static List<String> aliases(List<String> raw) {
        List<String> a = list(raw).stream().map(String::toLowerCase).distinct().toList();
        if (a.size() > MAX_ALIASES || a.stream().anyMatch(x -> x.length() > 80)) {
            throw new IllegalArgumentException("Up to " + MAX_ALIASES + " spoken names, each up to 80 characters.");
        }
        return a;
    }

    private static void found(int updated) {
        if (updated == 0) {
            throw notFound();
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "That isn't on the menu any more. Reload and try again.");
    }
}
