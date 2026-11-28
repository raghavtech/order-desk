package com.orderdesk.web;

import com.orderdesk.auth.CurrentUser;
import com.orderdesk.order.CustomerRepository;
import com.orderdesk.order.Order;
import com.orderdesk.order.OrderService;
import com.orderdesk.staff.Staff;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class OrderController {
    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    /** Today's orders and any still open from earlier, for the order board. */
    @GetMapping("/api/orders")
    public List<Order> board() {
        return orders.board(CurrentUser.get().locationId());
    }

    /** Orders for the kitchen display: open ones, and those made ready in the last hour for recall. */
    @GetMapping("/api/orders/kitchen")
    public List<Order> kitchen() {
        return orders.kitchen(CurrentUser.get().locationId());
    }

    @GetMapping("/api/orders/search")
    public List<Order> search(@RequestParam String q) {
        return orders.search(CurrentUser.get().locationId(), q);
    }

    @GetMapping("/api/orders/{id}")
    public Order get(@PathVariable String id) {
        return orders.find(CurrentUser.get().locationId(), id);
    }

    @GetMapping("/api/orders/{id}/history")
    public List<Order.Event> history(@PathVariable String id) {
        return orders.history(CurrentUser.get().locationId(), id);
    }

    /** Prices a cart and quotes a pickup time without placing anything. */
    @PostMapping("/api/orders/check")
    public OrderService.Checked check(@RequestBody OrderService.Draft d, @RequestParam(required = false) String editing) {
        return orders.check(CurrentUser.get().locationId(), d, editing);
    }

    @PostMapping("/api/orders")
    public Order place(@RequestBody OrderService.Draft d) {
        Staff s = CurrentUser.get();
        return orders.place(s.locationId(), OrderService.Actor.of(s), d);
    }

    @PutMapping("/api/orders/{id}")
    public Order edit(@PathVariable String id, @RequestBody OrderService.Draft d) {
        Staff s = CurrentUser.get();
        return orders.edit(s.locationId(), OrderService.Actor.of(s), id, d);
    }

    public record ActionRequest(OrderService.Action action, String reason) {}

    @PostMapping("/api/orders/{id}/actions")
    public Order act(@PathVariable String id, @RequestBody ActionRequest req) {
        if (req.action() == null) {
            throw new IllegalArgumentException("Say what to do with the order.");
        }
        Staff s = CurrentUser.get();
        return orders.act(s.locationId(), OrderService.Actor.of(s), id, req.action(), req.reason());
    }

    /** The customer with this phone number, to fill in their name during order entry. */
    @GetMapping("/api/customers/lookup")
    public ResponseEntity<CustomerRepository.Customer> customer(@RequestParam String phone) {
        return orders.customer(CurrentUser.get().locationId(), phone)
                .map(ResponseEntity::ok).orElse(ResponseEntity.noContent().build());
    }
}
