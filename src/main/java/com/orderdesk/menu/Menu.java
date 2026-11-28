package com.orderdesk.menu;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A whole menu as the screens and the cart validator see it. Archived records are left out. */
public record Menu(List<Station> stations, List<Category> categories, List<Item> items, List<ModifierGroup> groups) {

    public record Station(String id, String name, int sort) {}

    public record Category(String id, String name, int sort) {}

    public record Item(String id, String categoryId, String name, String description, long priceCents, int prepMinutes,
                       String stationId, List<String> allergens, List<String> tags, List<String> aliases,
                       boolean available, Integer availableFrom, Integer availableUntil, int sort,
                       List<String> groupIds) {

        /** Whether the item can be ordered at this minute of the shop's day. */
        public boolean servedAt(int minuteOfDay) {
            if (availableFrom == null || availableUntil == null) {
                return true;
            }
            return availableFrom <= availableUntil
                    ? minuteOfDay >= availableFrom && minuteOfDay < availableUntil
                    : minuteOfDay >= availableFrom || minuteOfDay < availableUntil;
        }
    }

    public record ModifierGroup(String id, String name, int minChoices, int maxChoices, int sort, List<Modifier> modifiers) {
        public boolean required() {
            return minChoices > 0;
        }
    }

    public record Modifier(String id, String groupId, String name, long priceDeltaCents, List<String> allergens,
                           List<String> aliases, boolean available, int sort) {}

    public Map<String, Item> itemsById() {
        return items.stream().collect(Collectors.toMap(Item::id, Function.identity()));
    }

    public Map<String, ModifierGroup> groupsById() {
        return groups.stream().collect(Collectors.toMap(ModifierGroup::id, Function.identity()));
    }

    public Map<String, Station> stationsById() {
        return stations.stream().collect(Collectors.toMap(Station::id, Function.identity()));
    }
}
