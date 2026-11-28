package com.orderdesk.call;

import java.util.List;

/**
 * Everything the assistant says, in Tamil, the way it's spoken at a takeaway counter: Tamil sentences, with dish
 * names, choices, prices and times as the menu and the clock give them (callers say those in English too).
 */
public class PhrasesTa extends Phrases {
    @Override
    public String opening(String shop) {
        if (!style.greeting().isBlank()) {
            return fill(style.greeting(), shop, null);
        }
        return pick("ஹாய், " + shop + "-க்கு அழைத்ததற்கு ரொம்ப நன்றி!", "வணக்கம், " + shop + "-க்கு அழைத்ததற்கு நன்றி.",
                "வணக்கம், " + shop + ".");
    }

    @Override
    public String intro(boolean recording) {
        String rec = recording ? "பதிவு" : "டிரான்ஸ்கிரைப்";
        String who = style.name().isBlank() ? "ஆட்டோமேட்டட் அசிஸ்டன்ட்" : style.name() + ", ஆட்டோமேட்டட் அசிஸ்டன்ட்";
        return pick("நான் " + who + ", இந்த அழைப்பு " + rec + " செய்யப்படுகிறது. ஒரு ஆளிடம் பேச வேண்டுமென்றால் எப்போது வேண்டுமானாலும் சொல்லுங்கள்.",
                "நான் " + who + ", இந்த அழைப்பு " + rec + " செய்யப்படுகிறது. எப்போது வேண்டுமானாலும் ஒரு ஆளிடம் பேசலாம்.",
                "இந்த அழைப்பு " + rec + " செய்யப்படுகிறது. ஆள் வேண்டுமென்றால் சொல்லுங்கள்.");
    }

    @Override
    public String recordingNotice(boolean recording) {
        return "இந்த அழைப்பு " + (recording ? "பதிவு" : "டிரான்ஸ்கிரைப்") + " செய்யப்படுகிறது.";
    }

    @Override
    public String askOrder() {
        return pick("இன்னைக்கு உங்களுக்கு என்ன வேண்டும்?", "உங்களுக்கு என்ன வேண்டும்?", "என்ன வேண்டும்?");
    }

    @Override
    public String todaysSpecials(List<String> dishes) {
        return "இன்றைய ஸ்பெஷல்: " + and(dishes) + ".";
    }

    @Override
    public String recommendToday(List<String> dishes) {
        return "இன்றைய ஸ்பெஷல்: " + String.join("; ", dishes) + ". ட்ரை பண்றீங்களா?";
    }

    @Override
    public String closed(String shop, String opens) {
        if (!style.closed().isBlank()) {
            return fill(style.closed(), shop, opens);
        }
        return "மன்னிக்கவும், இப்போது கடை மூடியிருக்கிறது." + (opens == null ? "" : " நாங்கள் " + opens + " திறப்போம்.");
    }

    @Override
    public String opensAt(java.time.ZonedDateTime when, java.time.ZonedDateTime now) {
        String t = time(when.toInstant().toEpochMilli(), when.getZone());
        long days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), when.toLocalDate());
        String[] names = {"திங்கள்", "செவ்வாய்", "புதன்", "வியாழன்", "வெள்ளி", "சனி", "ஞாயிறு"};
        return (days == 0 ? "இன்று" : days == 1 ? "நாளை" : names[when.getDayOfWeek().getValue() - 1]) + " " + t + "-க்கு";
    }

    @Override
    public String hoursToday(String open, String close) {
        return "இன்று " + open + " முதல் " + close + " வரை திறந்திருப்போம்.";
    }

    @Override
    public String closedToday(String opens) {
        return "இன்று கடை மூடியிருக்கும்." + (opens == null ? "" : " நாங்கள் " + opens + " திறப்போம்.");
    }

    @Override
    public String afterClosing(String close) {
        return "மன்னிக்கவும், நாங்கள் " + close + "-க்கு மூடிவிடுவோம். எத்தனை மணிக்கு பிக்கப் செய்வீர்கள்?";
    }

    @Override
    public String noProblem() {
        return "பரவாயில்லை.";
    }

    @Override
    public String languageOption(int number) {
        return "தமிழுக்கு " + number + " அழுத்துங்கள், அல்லது சொல்லுங்கள்.";
    }

    @Override
    public String languageAgain() {
        return "மன்னிக்கவும், புரியவில்லை. உங்கள் மொழிக்கான எண்ணை அழுத்துங்கள்.";
    }

    @Override
    public String anythingElse() {
        return pick("வேறு ஏதாவது வேண்டுமாங்க?", "வேறு ஏதாவது வேண்டுமா?", "வேறு ஏதாவது?");
    }

    @Override
    public String whatToOrder() {
        return askOrder();
    }

    @Override
    public String notCaught() {
        return pick("மன்னிக்கவும், எனக்கு சரியாகக் கேட்கவில்லைங்க.", "மன்னிக்கவும், எனக்கு சரியாகக் கேட்கவில்லை.", "மன்னிக்கவும்?");
    }

    @Override
    public String notOnMenu(List<String> things) {
        return "மன்னிக்கவும், எங்களிடம் " + and(things) + " இல்லை.";
    }

    @Override
    public String soldOut(String item) {
        return "மன்னிக்கவும், இன்று " + item + " தீர்ந்துவிட்டது.";
    }

    @Override
    public String notNow(String item) {
        return "மன்னிக்கவும், இந்த நேரத்தில் " + item + " கிடைக்காது.";
    }

    @Override
    public String choiceSoldOut(String choice) {
        return "மன்னிக்கவும், இன்று " + choice + " தீர்ந்துவிட்டது.";
    }

    @Override
    public String whichChoice(String group, String item, List<String> options, boolean several, int min) {
        String g = group.toLowerCase(java.util.Locale.ROOT);
        String q = several && min > 1 ? item + "-க்கு எந்த " + min + " " + g + " வேண்டும்?" : item + "-க்கு எந்த " + g + " வேண்டும்?";
        return q + " " + orList(options) + ".";
    }

    @Override
    public String tooMany(String group, String item, int max) {
        String g = group.toLowerCase(java.util.Locale.ROOT);
        return item + "-க்கு " + (max == 1 ? "ஒரு " + g : max + " " + g + " வரை") + " மட்டுமே தேர்ந்தெடுக்கலாம். எது வேண்டும்?";
    }

    @Override
    public String added(List<String> lines) {
        return and(lines) + ".";
    }

    @Override
    public String removed(List<String> names) {
        return "சரி, " + and(names) + " எடுத்துவிட்டேன்.";
    }

    @Override
    public String whichDish(String said, List<String> dishesWithPrices) {
        return "எந்த " + said + " வேண்டும்? எங்களிடம் " + and(dishesWithPrices) + " இருக்கிறது.";
    }

    @Override
    public String listDishes(String what, List<String> dishesWithPrices) {
        return "எங்களிடம் " + and(dishesWithPrices) + " இருக்கிறது. எது வேண்டும்?";
    }

    @Override
    public String recommend(List<String> dishes) {
        if (dishes.isEmpty()) {
            return "எல்லாமே ஆர்டருக்கு ஏற்ப ஃப்ரெஷ்ஷாக செய்கிறோம். உங்களுக்கு என்ன சாப்பிட விருப்பம்?";
        }
        if (dishes.size() == 1) {
            return "எங்கள் ஹவுஸ் ஸ்பெஷல் " + dishes.get(0) + ". ட்ரை பண்றீங்களா?";
        }
        return "எங்கள் ஹவுஸ் ஸ்பெஷல்ஸ்: " + String.join("; ", dishes) + ". ஏதாவது ட்ரை பண்றீங்களா?";
    }

    @Override
    public String vegetarianDishes(List<String> dishes) {
        return dishes.isEmpty() ? "மன்னிக்கவும், இன்று மெனுவில் சைவ உணவுகள் இல்லை."
                : "எங்கள் சைவ உணவுகள்: " + and(dishes) + ". எது வேண்டும்?";
    }

    @Override
    public String haveThat(List<String> lines) {
        return "மன்னிக்கவும். இதுவரை உங்கள் ஆர்டர்: " + and(lines) + ". வேறு ஏதாவது வேண்டுமா?";
    }

    @Override
    public String ofCourse() {
        return "கண்டிப்பாக. உங்களுக்கு என்ன வேண்டும்?";
    }

    @Override
    public String whatToAdd(int number) {
        return "கண்டிப்பாக. ஆர்டர் " + number + "-ல் என்ன சேர்க்க வேண்டும்?";
    }

    @Override
    public String amended(int number, String time) {
        return "முடிந்தது. ஆர்டர் " + number + " அப்டேட் செய்துவிட்டேன், " + time + "-க்கு ரெடி ஆகும். வேறு ஏதாவது வேண்டுமா?";
    }

    @Override
    public String separateOrder(int oldNumber, int newNumber, String time) {
        return "கிச்சன் ஏற்கனவே ஆர்டர் " + oldNumber + " ஆரம்பித்துவிட்டது, அதனால் இதை தனி ஆர்டராக போட்டிருக்கிறேன், நம்பர் " + newNumber
                + ". " + time + "-க்கு ரெடி ஆகும். வேறு ஏதாவது வேண்டுமா?";
    }

    @Override
    public String anythingElseHelp() {
        return "மன்னிக்கவும், கேட்கவில்லை. வேறு ஏதாவது உதவி வேண்டுமா?";
    }

    @Override
    public String askName() {
        return "ஆர்டரை யார் பெயரில் போட வேண்டும்?";
    }

    @Override
    public String confirmName(String name) {
        return "ஆர்டர் " + name + " பெயரில் தானே?";
    }

    @Override
    public String askPhoneSame(String lastDigits) {
        return "நீங்கள் அழைக்கும் நம்பர், கடைசியில் " + lastDigits + ", அதற்கே போன் செய்யலாமா?";
    }

    @Override
    public String askPhone() {
        return "உங்களை எந்த போன் நம்பரில் தொடர்பு கொள்ளலாம்?";
    }

    @Override
    public String badPhone() {
        return "மன்னிக்கவும், நம்பர் முழுசாக கேட்கவில்லை. ஒவ்வொரு எண்ணாக மீண்டும் சொல்ல முடியுமா?";
    }

    @Override
    public String askAllergy() {
        return "யாருக்காவது உணவு அலர்ஜி இருக்கிறதா?";
    }

    @Override
    public String askTime() {
        return "உடனே வேண்டுமா, இல்லை வேறு ஏதாவது நேரத்துக்கா?";
    }

    @Override
    public String badTime() {
        return "மன்னிக்கவும், எத்தனை மணிக்கு பிக்கப் செய்வீர்கள்? உதாரணமாக, உடனே, அல்லது 7:30.";
    }

    @Override
    public String readBack(List<String> lines, String allergy, List<String> warnings, String total, String time, boolean asap) {
        StringBuilder b = new StringBuilder("உங்கள் ஆர்டர்: ").append(and(lines)).append(". ");
        if (allergy != null && !allergy.isBlank()) {
            b.append("அலர்ஜியை குறித்துக்கொண்டேன்: ").append(allergy).append(". ");
            for (String w : warnings) {
                b.append("கவனிக்கவும்: ").append(w).append(' ');
            }
        }
        b.append("மொத்தம் ").append(total).append(", ").append(time).append(asap ? "-க்கு ரெடி ஆகும்" : "-க்கு பிக்கப்");
        return b.append(". ஆர்டர் போடட்டுமா?").toString();
    }

    @Override
    public String placed(int number, String time) {
        return pick("முடிந்தது! உங்கள் ஆர்டர் நம்பர் " + number + ", " + time + "-க்கு ரெடி ஆகும். வேறு ஏதாவது வேண்டுமா?",
                "உங்கள் ஆர்டர் நம்பர் " + number + ", " + time + "-க்கு ரெடி ஆகும். வேறு ஏதாவது வேண்டுமா?",
                "ஆர்டர் " + number + ", " + time + "-க்கு ரெடி. வேறு ஏதாவது?");
    }

    @Override
    public String whatToChange() {
        return "பரவாயில்லை. என்ன மாற்ற வேண்டும்?";
    }

    @Override
    public String readBackAgain() {
        return "ஆர்டர் போடட்டுமா?";
    }

    @Override
    public String goodbye(String shop) {
        if (!style.goodbye().isBlank()) {
            return fill(style.goodbye(), shop, null);
        }
        return pick(shop + "-க்கு அழைத்ததற்கு ரொம்ப நன்றி. சாப்பாட்டை ரசியுங்கள்!", shop + "-க்கு அழைத்ததற்கு நன்றி. வணக்கம்!",
                "நன்றி, வணக்கம்!");
    }

    @Override
    public String handoff() {
        return "ஒரு நிமிஷம், யாரையாவது கூப்பிடுகிறேன். தயவுசெய்து லைனில் இருங்கள்.";
    }

    @Override
    public String handoffWaiting() {
        return "இன்னும் சில நொடிகளில் ஒருவர் உங்களிடம் பேசுவார்.";
    }

    @Override
    public String takenOver() {
        return "இப்போது கனெக்ட் செய்கிறேன்.";
    }

    @Override
    public String askOrderNumber() {
        return "உங்கள் ஆர்டர் நம்பர் என்ன?";
    }

    @Override
    public String noOrderNumber(int number) {
        return "மன்னிக்கவும், இன்று ஆர்டர் " + number + " கிடைக்கவில்லை.";
    }

    @Override
    public String noSuchOrder() {
        return "மன்னிக்கவும், அந்த ஆர்டர் கிடைக்கவில்லை. உதவிக்கு யாரையாவது கூப்பிடுகிறேன்.";
    }

    @Override
    public String status(int number, String state, String time) {
        return switch (state) {
            case "READY" -> "ஆர்டர் " + number + " பிக்கப்புக்கு ரெடியாக இருக்கிறது.";
            case "PICKED_UP" -> "ஆர்டர் " + number + " ஏற்கனவே பிக்கப் செய்யப்பட்டுவிட்டது.";
            case "CANCELLED" -> "ஆர்டர் " + number + " கேன்சல் செய்யப்பட்டது.";
            case "IN_PROGRESS" -> "ஆர்டர் " + number + " இப்போது தயாராகிக்கொண்டிருக்கிறது, " + time + "-க்கு ரெடி ஆகும்.";
            case "SCHEDULED" -> "ஆர்டர் " + number + " " + time + "-க்கு பிக்கப்புக்கு புக் ஆகியிருக்கிறது.";
            default -> "ஆர்டர் " + number + " வரிசையில் இருக்கிறது, " + time + "-க்கு ரெடி ஆகும்.";
        };
    }

    @Override
    public String statusMany(List<int[]> numbersByState, List<String> sentences, boolean allReady) {
        if (allReady) {
            return "ஆர்டர்கள் " + and(numbersByState.stream().map(n -> String.valueOf(n[0])).toList()) + " எல்லாம் பிக்கப்புக்கு ரெடியாக இருக்கின்றன.";
        }
        return String.join(" ", sentences);
    }

    @Override
    public String price(String item, String price) {
        return item + " விலை " + price + ".";
    }

    @Override
    public String contains(String item, List<String> allergens) {
        return allergens.isEmpty() ? item + "-ல் பொதுவான அலர்ஜென்கள் எதுவும் இல்லை, ஆனால் ஏதாவது அலர்ஜி இருந்தால் சொல்லுங்கள்."
                : item + "-ல் " + and(allergens) + " இருக்கிறது.";
    }

    @Override
    public String vegetarian(String item, boolean vegetarian, boolean vegan) {
        return vegan ? "ஆமாம், " + item + " வீகன்." : vegetarian ? "ஆமாம், " + item + " சைவம்." : "இல்லை, " + item + " சைவம் இல்லை.";
    }

    @Override
    public String spice(String item, boolean spicy, boolean choosable) {
        return choosable ? item + "-ன் காரத்தை நீங்களே தேர்ந்தெடுக்கலாம்: mild, medium, hot அல்லது extra hot."
                : spicy ? "ஆமாம், " + item + " காரமாக இருக்கும்." : item + " காரம் குறைவாக இருக்கும்.";
    }

    @Override
    public String describe(String item, String description, String price) {
        return item + " விலை " + price + "." + (description.isBlank() ? "" : " " + description);
    }

    @Override
    public String haveIt(String item, String price) {
        return "ஆமாம், எங்களிடம் " + item + " இருக்கிறது, " + price + ". வேண்டுமா?";
    }

    @Override
    public String address(String address) {
        return address.isBlank() ? notSure() : "எங்கள் முகவரி: " + address + ".";
    }

    @Override
    public String notSure() {
        return "அதைப் பற்றி எனக்கு உறுதியாகத் தெரியவில்லை. வேண்டுமானால் யாரையாவது கூப்பிடுகிறேன்.";
    }

    @Override
    public String and(List<String> parts) {
        return joinWith(parts, " மற்றும் ");
    }

    @Override
    public String orList(List<String> parts) {
        return joinWith(parts, " அல்லது ");
    }

    @Override
    public String money(String formatted) {
        return spokenMoney(formatted, new String[] {"டாலர்", "சென்ட்", "ரூபாய்", "பைசா", "பவுண்ட்", "பென்ஸ்", "யூரோ", "சென்ட்"});
    }
}
