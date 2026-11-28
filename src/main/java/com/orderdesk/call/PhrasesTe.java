package com.orderdesk.call;

import java.util.List;

/**
 * Everything the assistant says, in Telugu, the way it's spoken at a takeaway counter: Telugu sentences, with dish
 * names, choices, prices and times as the menu and the clock give them (callers say those in English too).
 */
public class PhrasesTe extends Phrases {
    @Override
    public String opening(String shop) {
        if (!style.greeting().isBlank()) {
            return fill(style.greeting(), shop, null);
        }
        return pick("హాయ్, " + shop + " కి కాల్ చేసినందుకు చాలా థాంక్స్!", "నమస్కారం, " + shop + " కి కాల్ చేసినందుకు ధన్యవాదాలు.",
                "నమస్కారం, " + shop + ".");
    }

    @Override
    public String intro(boolean recording) {
        String rec = recording ? "రికార్డ్" : "ట్రాన్స్‌క్రైబ్";
        String who = style.name().isBlank() ? "ఆటోమేటెడ్ అసిస్టెంట్‌ని" : style.name() + ", ఆటోమేటెడ్ అసిస్టెంట్‌ని";
        return pick("నేను " + who + ", ఈ కాల్ " + rec + " అవుతోంది. మనిషితో మాట్లాడాలంటే ఎప్పుడైనా చెప్పండి.",
                "నేను " + who + ", ఈ కాల్ " + rec + " అవుతోంది. ఎప్పుడైనా మనిషితో మాట్లాడవచ్చు.",
                "ఈ కాల్ " + rec + " అవుతోంది. మనిషి కావాలంటే చెప్పండి.");
    }

    @Override
    public String recordingNotice(boolean recording) {
        return "ఈ కాల్ " + (recording ? "రికార్డ్" : "ట్రాన్స్‌క్రైబ్") + " అవుతోంది.";
    }

    @Override
    public String askOrder() {
        return pick("ఈరోజు మీకు ఏం కావాలి?", "మీకు ఏం కావాలి?", "ఏం కావాలి?");
    }

    @Override
    public String todaysSpecials(List<String> dishes) {
        return "ఈరోజు స్పెషల్: " + and(dishes) + ".";
    }

    @Override
    public String recommendToday(List<String> dishes) {
        return "ఈరోజు స్పెషల్: " + String.join("; ", dishes) + ". ట్రై చేస్తారా?";
    }

    @Override
    public String closed(String shop, String opens) {
        if (!style.closed().isBlank()) {
            return fill(style.closed(), shop, opens);
        }
        return "క్షమించండి, ఇప్పుడు షాప్ మూసి ఉంది." + (opens == null ? "" : " మేము " + opens + " తెరుస్తాం.");
    }

    @Override
    public String opensAt(java.time.ZonedDateTime when, java.time.ZonedDateTime now) {
        String t = time(when.toInstant().toEpochMilli(), when.getZone());
        long days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), when.toLocalDate());
        String[] names = {"సోమవారం", "మంగళవారం", "బుధవారం", "గురువారం", "శుక్రవారం", "శనివారం", "ఆదివారం"};
        return (days == 0 ? "ఈరోజు" : days == 1 ? "రేపు" : names[when.getDayOfWeek().getValue() - 1]) + " " + t + " కి";
    }

    @Override
    public String hoursToday(String open, String close) {
        return "ఈరోజు " + open + " నుండి " + close + " వరకు తెరిచి ఉంటాం.";
    }

    @Override
    public String closedToday(String opens) {
        return "ఈరోజు షాప్ మూసి ఉంటుంది." + (opens == null ? "" : " మేము " + opens + " తెరుస్తాం.");
    }

    @Override
    public String afterClosing(String close) {
        return "క్షమించండి, మేము " + close + " కి మూసేస్తాం. ఎన్ని గంటలకి పికప్ చేస్తారు?";
    }

    @Override
    public String noProblem() {
        return "పర్వాలేదు.";
    }

    @Override
    public String languageOption(int number) {
        return "తెలుగు కోసం " + number + " నొక్కండి, లేదా చెప్పండి.";
    }

    @Override
    public String languageAgain() {
        return "క్షమించండి, అర్థం కాలేదు. మీ భాషకి సంబంధించిన నంబర్ నొక్కండి.";
    }

    @Override
    public String anythingElse() {
        return pick("ఇంకా ఏమైనా కావాలా అండి?", "ఇంకా ఏమైనా కావాలా?", "ఇంకా ఏమైనా?");
    }

    @Override
    public String whatToOrder() {
        return askOrder();
    }

    @Override
    public String notCaught() {
        return pick("క్షమించండి అండి, నాకు సరిగ్గా వినపడలేదు.", "క్షమించండి, నాకు సరిగ్గా వినపడలేదు.", "క్షమించండి?");
    }

    @Override
    public String notOnMenu(List<String> things) {
        return "క్షమించండి, మా దగ్గర " + and(things) + " లేదు.";
    }

    @Override
    public String soldOut(String item) {
        return "క్షమించండి, ఈరోజు " + item + " అయిపోయింది.";
    }

    @Override
    public String notNow(String item) {
        return "క్షమించండి, ఈ సమయంలో " + item + " దొరకదు.";
    }

    @Override
    public String choiceSoldOut(String choice) {
        return "క్షమించండి, ఈరోజు " + choice + " అయిపోయింది.";
    }

    @Override
    public String whichChoice(String group, String item, List<String> options, boolean several, int min) {
        String g = group.toLowerCase(java.util.Locale.ROOT);
        String q = several && min > 1 ? item + " కి ఏ " + min + " " + g + " కావాలి?" : item + " కి ఏ " + g + " కావాలి?";
        return q + " " + orList(options) + ".";
    }

    @Override
    public String tooMany(String group, String item, int max) {
        String g = group.toLowerCase(java.util.Locale.ROOT);
        return item + " కి " + (max == 1 ? "ఒక్క " + g : max + " " + g + " వరకు") + " మాత్రమే ఎంచుకోవచ్చు. ఏది కావాలి?";
    }

    @Override
    public String added(List<String> lines) {
        return and(lines) + ".";
    }

    @Override
    public String removed(List<String> names) {
        return "సరే, " + and(names) + " తీసేశాను.";
    }

    @Override
    public String whichDish(String said, List<String> dishesWithPrices) {
        return "ఏ " + said + " కావాలి? మా దగ్గర " + and(dishesWithPrices) + " ఉన్నాయి.";
    }

    @Override
    public String listDishes(String what, List<String> dishesWithPrices) {
        return "మా దగ్గర " + and(dishesWithPrices) + " ఉన్నాయి. ఏది కావాలి?";
    }

    @Override
    public String recommend(List<String> dishes) {
        if (dishes.isEmpty()) {
            return "అన్నీ ఆర్డర్ ప్రకారం ఫ్రెష్‌గా చేస్తాం. మీకు ఏం తినాలని ఉంది?";
        }
        if (dishes.size() == 1) {
            return "మా హౌస్ స్పెషల్ " + dishes.get(0) + ". ట్రై చేస్తారా?";
        }
        return "మా హౌస్ స్పెషల్స్: " + String.join("; ", dishes) + ". ఏదైనా ట్రై చేస్తారా?";
    }

    @Override
    public String vegetarianDishes(List<String> dishes) {
        return dishes.isEmpty() ? "క్షమించండి, ఈరోజు మెనూలో వెజిటేరియన్ వంటకాలు లేవు."
                : "మా వెజిటేరియన్ వంటకాలు: " + and(dishes) + ". ఏది కావాలి?";
    }

    @Override
    public String haveThat(List<String> lines) {
        return "క్షమించండి. ఇప్పటివరకు మీ ఆర్డర్: " + and(lines) + ". ఇంకా ఏమైనా కావాలా?";
    }

    @Override
    public String ofCourse() {
        return "తప్పకుండా. మీకు ఏం కావాలి?";
    }

    @Override
    public String whatToAdd(int number) {
        return "తప్పకుండా. ఆర్డర్ " + number + " కి ఏం యాడ్ చేయాలి?";
    }

    @Override
    public String amended(int number, String time) {
        return "అయిపోయింది. ఆర్డర్ " + number + " అప్‌డేట్ చేశాను, " + time + " కి రెడీ అవుతుంది. ఇంకా ఏమైనా కావాలా?";
    }

    @Override
    public String separateOrder(int oldNumber, int newNumber, String time) {
        return "కిచెన్ ఇప్పటికే ఆర్డర్ " + oldNumber + " మొదలుపెట్టింది, అందుకే దీన్ని వేరే ఆర్డర్‌గా పెట్టాను, నంబర్ " + newNumber
                + ". " + time + " కి రెడీ అవుతుంది. ఇంకా ఏమైనా కావాలా?";
    }

    @Override
    public String anythingElseHelp() {
        return "క్షమించండి, వినపడలేదు. ఇంకా ఏమైనా సహాయం కావాలా?";
    }

    @Override
    public String askName() {
        return "ఆర్డర్ ఏ పేరు మీద పెట్టాలి?";
    }

    @Override
    public String confirmName(String name) {
        return "ఆర్డర్ " + name + " పేరు మీదేనా?";
    }

    @Override
    public String askPhoneSame(String lastDigits) {
        return "మీరు కాల్ చేస్తున్న నంబర్, చివర " + lastDigits + ", దానికే ఫోన్ చేయొచ్చా?";
    }

    @Override
    public String askPhone() {
        return "మిమ్మల్ని ఏ ఫోన్ నంబర్‌లో కాంటాక్ట్ చేయాలి?";
    }

    @Override
    public String badPhone() {
        return "క్షమించండి, నంబర్ పూర్తిగా వినపడలేదు. ఒక్కో అంకె మళ్ళీ చెప్తారా?";
    }

    @Override
    public String askAllergy() {
        return "ఎవరికైనా ఫుడ్ అలర్జీ ఉందా?";
    }

    @Override
    public String askTime() {
        return "వెంటనే కావాలా, లేక తర్వాత ఏదైనా టైమ్‌కా?";
    }

    @Override
    public String badTime() {
        return "క్షమించండి, ఎన్ని గంటలకి పికప్ చేస్తారు? ఉదాహరణకి, వెంటనే, లేదా 7:30.";
    }

    @Override
    public String readBack(List<String> lines, String allergy, List<String> warnings, String total, String time, boolean asap) {
        StringBuilder b = new StringBuilder("మీ ఆర్డర్: ").append(and(lines)).append(". ");
        if (allergy != null && !allergy.isBlank()) {
            b.append("అలర్జీ నోట్ చేశాను: ").append(allergy).append(". ");
            for (String w : warnings) {
                b.append("గమనించండి: ").append(w).append(' ');
            }
        }
        b.append("మొత్తం ").append(total).append(", ").append(time).append(asap ? " కి రెడీ అవుతుంది" : " కి పికప్");
        return b.append(". ఆర్డర్ పెట్టమంటారా?").toString();
    }

    @Override
    public String placed(int number, String time) {
        return pick("అయిపోయింది! మీ ఆర్డర్ నంబర్ " + number + ", " + time + " కి రెడీ అవుతుంది. ఇంకా ఏమైనా కావాలా?",
                "మీ ఆర్డర్ నంబర్ " + number + ", " + time + " కి రెడీ అవుతుంది. ఇంకా ఏమైనా కావాలా?",
                "ఆర్డర్ " + number + ", " + time + " కి రెడీ. ఇంకా ఏమైనా?");
    }

    @Override
    public String whatToChange() {
        return "పర్వాలేదు. ఏం మార్చాలి?";
    }

    @Override
    public String readBackAgain() {
        return "ఆర్డర్ పెట్టమంటారా?";
    }

    @Override
    public String goodbye(String shop) {
        if (!style.goodbye().isBlank()) {
            return fill(style.goodbye(), shop, null);
        }
        return pick(shop + " కి కాల్ చేసినందుకు చాలా థాంక్స్. భోజనం ఎంజాయ్ చేయండి!", shop + " కి కాల్ చేసినందుకు ధన్యవాదాలు. నమస్కారం!",
                "థాంక్స్, నమస్కారం!");
    }

    @Override
    public String handoff() {
        return "ఒక్క నిమిషం, ఎవరినైనా పిలుస్తాను. దయచేసి లైన్‌లో ఉండండి.";
    }

    @Override
    public String handoffWaiting() {
        return "ఒక్క క్షణంలో ఎవరైనా మీతో మాట్లాడతారు.";
    }

    @Override
    public String takenOver() {
        return "ఇప్పుడు కనెక్ట్ చేస్తున్నాను.";
    }

    @Override
    public String askOrderNumber() {
        return "మీ ఆర్డర్ నంబర్ ఎంత?";
    }

    @Override
    public String noOrderNumber(int number) {
        return "క్షమించండి, ఈరోజు ఆర్డర్ " + number + " కనిపించలేదు.";
    }

    @Override
    public String noSuchOrder() {
        return "క్షమించండి, ఆ ఆర్డర్ కనిపించలేదు. సహాయానికి ఎవరినైనా పిలుస్తాను.";
    }

    @Override
    public String status(int number, String state, String time) {
        return switch (state) {
            case "READY" -> "ఆర్డర్ " + number + " పికప్‌కి రెడీగా ఉంది.";
            case "PICKED_UP" -> "ఆర్డర్ " + number + " ఇప్పటికే పికప్ అయిపోయింది.";
            case "CANCELLED" -> "ఆర్డర్ " + number + " క్యాన్సిల్ అయింది.";
            case "IN_PROGRESS" -> "ఆర్డర్ " + number + " ఇప్పుడు తయారవుతోంది, " + time + " కి రెడీ అవుతుంది.";
            case "SCHEDULED" -> "ఆర్డర్ " + number + " " + time + " కి పికప్‌కి బుక్ అయింది.";
            default -> "ఆర్డర్ " + number + " క్యూలో ఉంది, " + time + " కి రెడీ అవుతుంది.";
        };
    }

    @Override
    public String statusMany(List<int[]> numbersByState, List<String> sentences, boolean allReady) {
        if (allReady) {
            return "ఆర్డర్లు " + and(numbersByState.stream().map(n -> String.valueOf(n[0])).toList()) + " అన్నీ పికప్‌కి రెడీగా ఉన్నాయి.";
        }
        return String.join(" ", sentences);
    }

    @Override
    public String price(String item, String price) {
        return item + " ధర " + price + ".";
    }

    @Override
    public String contains(String item, List<String> allergens) {
        return allergens.isEmpty() ? item + " లో సాధారణ అలర్జెన్స్ ఏవీ లేవు, కానీ ఏదైనా అలర్జీ ఉంటే చెప్పండి."
                : item + " లో " + and(allergens) + " ఉన్నాయి.";
    }

    @Override
    public String vegetarian(String item, boolean vegetarian, boolean vegan) {
        return vegan ? "అవును, " + item + " వీగన్." : vegetarian ? "అవును, " + item + " వెజిటేరియన్." : "లేదు, " + item + " వెజిటేరియన్ కాదు.";
    }

    @Override
    public String spice(String item, boolean spicy, boolean choosable) {
        return choosable ? item + " కారం మీరే ఎంచుకోవచ్చు: mild, medium, hot లేదా extra hot."
                : spicy ? "అవును, " + item + " కారంగా ఉంటుంది." : item + " కారం తక్కువగా ఉంటుంది.";
    }

    @Override
    public String describe(String item, String description, String price) {
        return item + " ధర " + price + "." + (description.isBlank() ? "" : " " + description);
    }

    @Override
    public String haveIt(String item, String price) {
        return "అవును, మా దగ్గర " + item + " ఉంది, " + price + ". కావాలా?";
    }

    @Override
    public String address(String address) {
        return address.isBlank() ? notSure() : "మా అడ్రస్: " + address + ".";
    }

    @Override
    public String notSure() {
        return "దాని గురించి నాకు ఖచ్చితంగా తెలియదు. కావాలంటే ఎవరినైనా పిలుస్తాను.";
    }

    @Override
    public String and(List<String> parts) {
        return joinWith(parts, " మరియు ");
    }

    @Override
    public String orList(List<String> parts) {
        return joinWith(parts, " లేదా ");
    }

    @Override
    public String money(String formatted) {
        return spokenMoney(formatted, new String[] {"డాలర్లు", "సెంట్లు", "రూపాయలు", "పైసలు", "పౌండ్లు", "పెన్స్", "యూరోలు", "సెంట్లు"});
    }
}
