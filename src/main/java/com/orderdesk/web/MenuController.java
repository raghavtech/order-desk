package com.orderdesk.web;

import com.orderdesk.auth.CurrentUser;
import com.orderdesk.menu.Allergens;
import com.orderdesk.menu.Menu;
import com.orderdesk.menu.MenuService;
import com.orderdesk.menu.SampleMenu;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/** The menu. Everyone signed in reads it; the owner edits it; receptionists can also 86 items and choices. */
@RestController
@RequestMapping("/api/menu")
public class MenuController {
    private final MenuService menu;
    private final SampleMenu sample;

    public MenuController(MenuService menu, SampleMenu sample) {
        this.menu = menu;
        this.sample = sample;
    }

    @GetMapping
    public Menu get() {
        return menu.get(CurrentUser.get().locationId());
    }

    /** The allergens and tags an item can have, for the menu editor. */
    @GetMapping("/vocabulary")
    public Map<String, Object> vocabulary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("allergens", Allergens.NAMES);
        out.put("tags", new TreeSet<>(MenuService.TAGS));
        return out;
    }

    @PostMapping("/sample")
    public Map<String, Integer> loadSample() {
        return Map.of("items", sample.load(CurrentUser.get()));
    }

    public record Named(String name, Integer sort) {}

    public record Available(boolean available) {}

    @PostMapping("/stations")
    public Map<String, String> createStation(@RequestBody Named req) {
        return Map.of("id", menu.createStation(CurrentUser.get(), req.name()));
    }

    @PutMapping("/stations/{id}")
    public Map<String, Boolean> updateStation(@PathVariable String id, @RequestBody Named req) {
        menu.updateStation(CurrentUser.get(), id, req.name(), req.sort() == null ? 0 : req.sort());
        return Map.of("ok", true);
    }

    @DeleteMapping("/stations/{id}")
    public Map<String, Boolean> deleteStation(@PathVariable String id) {
        menu.archiveStation(CurrentUser.get(), id);
        return Map.of("ok", true);
    }

    @PostMapping("/categories")
    public Map<String, String> createCategory(@RequestBody Named req) {
        return Map.of("id", menu.createCategory(CurrentUser.get(), req.name()));
    }

    @PutMapping("/categories/{id}")
    public Map<String, Boolean> updateCategory(@PathVariable String id, @RequestBody Named req) {
        menu.updateCategory(CurrentUser.get(), id, req.name(), req.sort() == null ? 0 : req.sort());
        return Map.of("ok", true);
    }

    @DeleteMapping("/categories/{id}")
    public Map<String, Boolean> deleteCategory(@PathVariable String id) {
        menu.archiveCategory(CurrentUser.get(), id);
        return Map.of("ok", true);
    }

    @PostMapping("/items")
    public Map<String, String> createItem(@RequestBody MenuService.ItemInput req) {
        return Map.of("id", menu.createItem(CurrentUser.get(), req));
    }

    @PutMapping("/items/{id}")
    public Map<String, Boolean> updateItem(@PathVariable String id, @RequestBody MenuService.ItemInput req) {
        menu.updateItem(CurrentUser.get(), id, req);
        return Map.of("ok", true);
    }

    @DeleteMapping("/items/{id}")
    public Map<String, Boolean> deleteItem(@PathVariable String id) {
        menu.archiveItem(CurrentUser.get(), id);
        return Map.of("ok", true);
    }

    @PostMapping("/items/{id}/available")
    public Map<String, Boolean> itemAvailable(@PathVariable String id, @RequestBody Available req) {
        menu.setItemAvailable(CurrentUser.get(), id, req.available());
        return Map.of("available", req.available());
    }

    @PostMapping("/modifiers/{id}/available")
    public Map<String, Boolean> modifierAvailable(@PathVariable String id, @RequestBody Available req) {
        menu.setModifierAvailable(CurrentUser.get(), id, req.available());
        return Map.of("available", req.available());
    }

    @PostMapping("/groups")
    public Map<String, String> createGroup(@RequestBody MenuService.GroupInput req) {
        return Map.of("id", menu.createGroup(CurrentUser.get(), req));
    }

    @PutMapping("/groups/{id}")
    public Map<String, Boolean> updateGroup(@PathVariable String id, @RequestBody MenuService.GroupInput req) {
        menu.updateGroup(CurrentUser.get(), id, req);
        return Map.of("ok", true);
    }

    @DeleteMapping("/groups/{id}")
    public Map<String, Boolean> deleteGroup(@PathVariable String id) {
        menu.archiveGroup(CurrentUser.get(), id);
        return Map.of("ok", true);
    }
}
