package com.termant.app;

/** State of one utterance: previews are at most once and corrections cancel pending actions. */
final class IncrementalSession {
    private String partial = "", finalText = "", person = "";
    private boolean appClaimed, appReady, personClaimed, cancelled, finished;

    synchronized void partial(String text) {
        if (finished || cancelled) return;
        partial = text == null ? "" : text;
        if (IncrementalSpeech.negative(partial) || (appClaimed && !IncrementalSpeech.whatsapp(partial))) cancelled = true;
        if (personClaimed && !person.equals(IncrementalSpeech.person(partial))) cancelled = true;
    }

    synchronized boolean claimApp() {
        if (cancelled || appClaimed || !IncrementalSpeech.whatsapp(partial)) return false;
        appClaimed = true;
        return true;
    }

    synchronized void appResult(boolean ready) {
        appReady = ready && !cancelled;
        if (!ready) cancelled = true;
    }

    synchronized String claimPerson() {
        if (cancelled || !appReady || personClaimed) return "";
        String value = IncrementalSpeech.person(partial);
        if (value.isEmpty() || (finished && !value.equals(IncrementalSpeech.person(finalText)))) return "";
        person = value;
        personClaimed = true;
        return person;
    }

    synchronized boolean allowApp() {
        return !cancelled && appClaimed && IncrementalSpeech.whatsapp(partial)
                && (!finished || IncrementalSpeech.whatsapp(finalText));
    }

    synchronized boolean allowPerson(String name) {
        return allowApp() && personClaimed && person.equals(name)
                && name.equals(IncrementalSpeech.person(partial))
                && (!finished || name.equals(IncrementalSpeech.person(finalText)));
    }

    synchronized void finish(String text) {
        finished = true;
        finalText = text == null ? "" : text;
        if (!IncrementalSpeech.whatsapp(finalText)) cancelled = true;
        if (personClaimed && !person.equals(IncrementalSpeech.person(finalText))) cancelled = true;
    }

    synchronized void cancel() { cancelled = true; }
    synchronized boolean isCancelled() { return cancelled; }
    synchronized boolean isFinished() { return finished; }
    synchronized boolean ready() { return appReady; }
    synchronized boolean appClaimed() { return appClaimed; }
}
