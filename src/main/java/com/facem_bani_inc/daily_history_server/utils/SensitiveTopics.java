package com.facem_bani_inc.daily_history_server.utils;

import com.facem_bani_inc.daily_history_server.entity.Event;

import java.util.regex.Pattern;

/**
 * Topics the app still teaches, but handles with care.
 * <p>
 * On 24 December 2026 the generator made the founding of the Ku Klux Klan the story of the
 * day and built a what-if game that put the player in the founder's chair, with voter
 * intimidation as one of the moves. Nothing upstream filters for this, so the check sits
 * here, on the way out: it covers the whole archive and needs neither an app update nor a
 * database change.
 */
public final class SensitiveTopics {

    /** Hate groups. The story stays readable, last in the day, and is never a game. */
    private static final Pattern HATE_GROUP = Pattern.compile(
            "ku[ _-]klux|\\bklan\\b|white supremac|neo-?nazi|nazi party", Pattern.CASE_INSENSITIVE);

    /** Mass murder and enslavement. These can lead a day, but nobody plays them. */
    private static final Pattern ATROCITY = Pattern.compile(
            "holocaust|shoah|genocid|auschwitz|treblinka|sobib|dachau|buchenwald|kristallnacht"
                    + "|concentration camp|extermination|ethnic cleansing|lynch|massacre|pogrom|srebrenica"
                    + "|slave trade|terror(ist)? attack|mass shooting", Pattern.CASE_INSENSITIVE);

    private SensitiveTopics() {
    }

    public static boolean neverLeads(Event event) {
        return HATE_GROUP.matcher(text(event)).find();
    }

    public static boolean neverAGame(Event event) {
        String text = text(event);
        return HATE_GROUP.matcher(text).find() || ATROCITY.matcher(text).find();
    }

    private static String text(Event event) {
        String title = event.getTitleTranslations() == null ? "" : event.getTitleTranslations().getEn();
        return title + " " + event.getSourceUrl();
    }
}
