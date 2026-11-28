package com.orderdesk.call;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Everything the assistant says, in English. Kept apart from the conversation logic so each language can have its
 * own phrases: the logic decides what to say, the phrases only say it.
 */
public class Phrases {
    public String greeting(String shop, boolean recording) {
        return "Thanks for calling " + shop + ". This is the automated assistant, and this call is "
                + (recording ? "recorded" : "transcribed") + ". You can ask for a person at any time. What can I get for you?";
    }

    public String anythingElse() {
        return "Anything else?";
    }

    public String whatToOrder() {
        return "What would you like to order?";
    }

    public String notCaught() {
        return "Sorry, I didn't catch that.";
    }

    public String notOnMenu(List<String> things) {
        return "Sorry, we don't have " + join(things) + ".";
    }

    public String soldOut(String item) {
        return "Sorry, the " + item + " is sold out today.";
    }

    public String notNow(String item) {
        return "Sorry, the " + item + " isn't available at this time of day.";
    }

    public String choiceSoldOut(String choice) {
        return "Sorry, " + choice + " is sold out today.";
    }

    public String whichChoice(String group, String item, List<String> options, boolean several, int min) {
        String g = group.toLowerCase(Locale.ROOT);
        String q = several && min > 1 ? "Which " + min + " " + g + " options would you like for the " + item + "?"
                : "Which " + g + " would you like for the " + item + "?";
        return q + " " + capitalize(or(options)) + ".";
    }

    public String tooMany(String group, String item, int max) {
        return "The " + item + " can have " + (max == 1 ? "one " + group.toLowerCase(Locale.ROOT) : "up to " + max + " " + group.toLowerCase(Locale.ROOT) + " options") + ". Which would you like?";
    }

    public String added(List<String> lines) {
        return capitalize(join(lines)) + ".";
    }

    public String removed(List<String> names) {
        return "Okay, I've taken off the " + join(names) + ".";
    }

    /** "Which biryani would you like? We have the Hyderabadi dum biryani, $16.99, and the Lucknowi biryani, $17.99." */
    public String whichDish(String said, List<String> dishesWithPrices) {
        return "Which " + said + " would you like? We have " + join(dishesWithPrices.stream().map(d -> "the " + d).toList()) + ".";
    }

    public String listDishes(String what, List<String> dishesWithPrices) {
        return "We have " + join(dishesWithPrices.stream().map(d -> "the " + d).toList()) + ". Which would you like?";
    }

    /** House specials, each with a short description from the menu. */
    public String recommend(List<String> dishes) {
        if (dishes.isEmpty()) {
            return "Everything is made fresh to order. Is there a dish you're in the mood for?";
        }
        if (dishes.size() == 1) {
            return "Our house special is the " + dishes.get(0) + ". Would you like to try it?";
        }
        StringBuilder b = new StringBuilder("Our house specials are the ");
        for (int i = 0; i < dishes.size(); i++) {
            b.append(i == 0 ? "" : i == dishes.size() - 1 ? "; and the " : "; the ").append(dishes.get(i));
        }
        return b.append(". Would you like to try one?").toString();
    }

    public String vegetarianDishes(List<String> dishes) {
        return dishes.isEmpty() ? "I'm sorry, we don't have vegetarian dishes on the menu today."
                : "Our vegetarian dishes include the " + join(dishes) + ". Which would you like?";
    }

    public String haveThat(List<String> lines) {
        return "Sorry about that. So far I have " + join(lines) + ". Anything else?";
    }

    public String ofCourse() {
        return "Of course. What would you like to order?";
    }

    public String whatToAdd(int number) {
        return "Of course. What would you like to add to order " + number + "?";
    }

    public String amended(int number, String time) {
        return "Done. I've updated order " + number + ", and it'll be ready at " + time + ". Anything else?";
    }

    public String separateOrder(int oldNumber, int newNumber, String time) {
        return "The kitchen has already started order " + oldNumber + ", so I've put this in a separate order, number " + newNumber
                + ". It'll be ready at " + time + ". Anything else?";
    }

    public String anythingElseHelp() {
        return "Sorry, I didn't catch that. Is there anything else I can help with?";
    }

    public String askName() {
        return "What name should I put the order under?";
    }

    public String confirmName(String name) {
        return "Is the order for " + name + "?";
    }

    public String askPhoneSame(String lastDigits) {
        return "Is the number you're calling from, ending in " + lastDigits + ", the best one to reach you?";
    }

    public String askPhone() {
        return "What's the best phone number to reach you?";
    }

    public String badPhone() {
        return "Sorry, I didn't get the whole number. Could you say it again, digit by digit?";
    }

    public String askAllergy() {
        return "Does anyone have a food allergy we should know about?";
    }

    public String askTime() {
        return "Would you like it as soon as possible, or for a later time?";
    }

    public String badTime() {
        return "Sorry, what time would you like to pick it up? For example, as soon as possible, or 7:30.";
    }

    public String readBack(List<String> lines, String allergy, List<String> warnings, String total, String time, boolean asap) {
        StringBuilder b = new StringBuilder("So that's ").append(join(lines)).append(". ");
        if (allergy != null && !allergy.isBlank()) {
            b.append("I've noted the allergy: ").append(allergy).append(". ");
            for (String w : warnings) {
                b.append("Please note, the ").append(lowerFirst(w)).append(' ');
            }
        }
        b.append("Your total is ").append(total).append(", ");
        b.append(asap ? "ready at " : "for pickup at ").append(time).append(". Shall I place the order?");
        return b.toString();
    }

    public String requestedFull(String message) {
        return message;
    }

    public String placed(int number, String time) {
        return "Your order number is " + number + ", and it'll be ready at " + time + ". Anything else?";
    }

    public String whatToChange() {
        return "No problem. What would you like to change?";
    }

    public String readBackAgain() {
        return "Shall I place the order?";
    }

    public String goodbye(String shop) {
        return "Thanks for calling " + shop + ". Goodbye!";
    }

    public String goodbyeNoOrder(String shop) {
        return "No problem. Thanks for calling " + shop + ". Goodbye!";
    }

    public String handoff() {
        return "Let me get someone for you. Please hold on.";
    }

    public String handoffWaiting() {
        return "Someone will be with you in a moment.";
    }

    public String callback(String lastDigits) {
        return "Sorry, everyone's busy right now. We'll call you back" + (lastDigits == null ? "" : " on the number ending in " + lastDigits)
                + " as soon as we can. Goodbye.";
    }

    public String takenOver() {
        return "Connecting you now.";
    }

    public String askOrderNumber() {
        return "What's your order number?";
    }

    public String noOrderNumber(int number) {
        return "Sorry, I can't find an order " + number + " today.";
    }

    public String noSuchOrder() {
        return "Sorry, I couldn't find that order. Let me get someone to help.";
    }

    public String status(int number, String state, String time) {
        return switch (state) {
            case "READY" -> "Order " + number + " is ready for pickup.";
            case "PICKED_UP" -> "Order " + number + " has already been picked up.";
            case "CANCELLED" -> "Order " + number + " was cancelled.";
            case "IN_PROGRESS" -> "Order " + number + " is being made now, and should be ready at " + time + ".";
            case "SCHEDULED" -> "Order " + number + " is booked for pickup at " + time + ".";
            default -> "Order " + number + " is in the queue, and should be ready at " + time + ".";
        };
    }

    /** Several orders today for this number. */
    public String statusMany(List<int[]> numbersByState, List<String> sentences, boolean allReady) {
        if (allReady) {
            return "Orders " + join(numbersByState.stream().map(n -> String.valueOf(n[0])).toList()) + " are all ready for pickup.";
        }
        return String.join(" ", sentences);
    }

    public String price(String item, String price) {
        return "The " + item + " is " + price + ".";
    }

    public String contains(String item, List<String> allergens) {
        return allergens.isEmpty() ? "The " + item + " has none of the common allergens listed, but please tell us about any allergy."
                : "The " + item + " contains " + join(allergens) + ".";
    }

    public String vegetarian(String item, boolean vegetarian, boolean vegan) {
        return vegan ? "Yes, the " + item + " is vegan." : vegetarian ? "Yes, the " + item + " is vegetarian." : "No, the " + item + " isn't vegetarian.";
    }

    public String spice(String item, boolean spicy, boolean choosable) {
        return choosable ? "You can choose how spicy the " + item + " is: mild, medium, hot or extra hot."
                : spicy ? "Yes, the " + item + " is spicy." : "The " + item + " is mild.";
    }

    public String describe(String item, String description, String price) {
        return "The " + item + " is " + price + (description.isBlank() ? "." : ". " + description);
    }

    public String haveIt(String item, String price) {
        return "Yes, we have " + item + ", for " + price + ". Would you like some?";
    }

    public String address(String address) {
        return address.isBlank() ? "I'm not sure about that. I can get someone if you'd like." : "We're at " + address + ".";
    }

    public String notSure() {
        return "I'm not sure about that. I can get someone if you'd like.";
    }

    public String line(int qty, String item, List<String> choices, String note) {
        StringBuilder b = new StringBuilder().append(qty).append(' ').append(item);
        if (!choices.isEmpty()) {
            b.append(", ").append(String.join(", ", choices));
        }
        if (note != null && !note.isBlank()) {
            b.append(", ").append(note);
        }
        return b.toString();
    }

    public String time(long ms, ZoneId zone) {
        return DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(Instant.ofEpochMilli(ms).atZone(zone));
    }

    public static String join(List<String> parts) {
        if (parts.isEmpty()) {
            return "";
        }
        if (parts.size() == 1) {
            return parts.get(0);
        }
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
    }

    public static String or(List<String> parts) {
        if (parts.size() <= 1) {
            return String.join("", parts);
        }
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " or " + parts.get(parts.size() - 1);
    }

    public static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static String lowerFirst(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
