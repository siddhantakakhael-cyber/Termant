package com.termant.app;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/** Heuristics for screen controls; unknown actions fail closed rather than asking for a blind tap. */
final class ScreenActionPolicy {
    enum Decision { ALLOW, APPROVE, REFUSE }

    // A label is evidence, not proof of what an app will do. Match action labels,
    // not incidental words in the middle of ordinary chat titles or page content.
    private static final Pattern FINAL_ACTION = Pattern.compile(
            "(?iu)^(?:send|submit|post|publish|share|upload|pay|purchase|buy|transfer|checkout|"
            + "place\\s+order|confirm|delete|remove|uninstall|erase|reset|"
            + "clear\\s+(?:all|data|history|storage)|allow|grant|revoke|"
            + "(?:change|update)\\s+(?:password|passcode|pin|permissions?|email|phone\\s+number|account|security)|"
            + "(?:deactivate|close)\\s+account|(?:enable|disable)\\s+(?:two.factor|2fa|authentication)|"
            + "save\\s+(?:password|passcode|pin|permissions?|account\\s+changes)|"
            + "sign\\s*out|log\\s*out|logout|"
            + "भेजो|भेजें|भेजना|भेज|भेजिए|हटाओ|हटाएं|हटाएँ|मिटाओ|मिटाएं|मिटाएँ|"
            + "डिलीट|सबमिट|भुगतान|खरीदो|खरीदें|अनुमति|bhejo|bhejna|hatao|bhej|bhejiye)"
            + "(?=$|[^\\p{L}\\p{M}\\p{N}]).*$");
    private static final Pattern CONTEXTUAL = Pattern.compile(
            "(?iu)^\\s*(?:next|continue|ok|okay|yes|proceed|save|clear|अगला|आगे|ठीक|हाँ|हां|सहेजें)\\s*$");
    private static final Pattern HIGH_RISK_CONTEXT = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{M}\\p{N}])(?:delete|remove|erase|reset|pay|payment|purchase|buy|order|"
            + "transfer|send|submit|publish|share|upload|uninstall|permission|password|account|"
            + "security|मिटाओ|मिटाएं|हटाओ|हटाएं|डिलीट|भेज|भेजें|भुगतान|अनुमति|पासवर्ड|खाता)"
            + "(?:$|[^\\p{L}\\p{M}\\p{N}])");
    private static final Pattern CONFIRMATION = Pattern.compile(
            "(?iu)\\b(?:are you sure|cannot be undone|can't be undone|permanently|confirm(?:ation)?)\\b|"
            + "(?:क्या आप सुनिश्चित|पक्का|पुष्टि|वापस नहीं)");
    private static final Pattern SECURITY_CONTEXT = Pattern.compile(
            "(?iu)(?:password|passcode|\\bpin\\b|permission|security|account|पासवर्ड|अनुमति|खाता)");
    private static final Pattern SAVE = Pattern.compile("(?iu)^(?:save|apply|update|सहेजें)$");
    static boolean securityContext(String label) { return SECURITY_CONTEXT.matcher(normalize(label)).find(); }
    static boolean saveControl(String label) { return SAVE.matcher(normalize(label)).matches(); }
    private static final Pattern SEARCH_FIELD = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{M}\\p{N}])(?:search|खोज|खोजें|खोजो|खोजना)(?:$|[^\\p{L}\\p{M}\\p{N}])");
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{M}\\p{N}])(?:password|passcode|pin|otp|पासवर्ड|पिन|ओटीपी)(?:$|[^\\p{L}\\p{M}\\p{N}])");
    private ScreenActionPolicy() { }

    private static String normalize(String label) {
        if (label == null) return "";
        String source = Normalizer.normalize(label, Normalizer.Form.NFKC);
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (Character.getType(c) != Character.FORMAT) clean.append(c);
        }
        return clean.toString().trim();
    }
    static boolean usableLabel(String label) {
        if (label == null || label.trim().isEmpty() || label.length() > 200) return false;
        for (int i = 0; i < label.length(); i++) if (Character.isISOControl(label.charAt(i))) return false;
        return !normalize(label).isEmpty();
    }
    static boolean needsTapApproval(String label) {
        return usableLabel(label) && FINAL_ACTION.matcher(normalize(label)).matches();
    }
    static boolean contextDependent(String label) { return CONTEXTUAL.matcher(normalize(label)).matches(); }
    static boolean seriousContext(String label) { return HIGH_RISK_CONTEXT.matcher(normalize(label)).find(); }
    static boolean confirmationContext(String label) {
        String normalized = normalize(label);
        return CONFIRMATION.matcher(normalized).find() && HIGH_RISK_CONTEXT.matcher(normalized).find();
    }

    /** Android does not expose the IME button's action reliably: unknown Enter is refused, not prompted. */
    static boolean routineSearchEnter(String id, String hint, String description,
                                     boolean focused, boolean enabled, boolean editable,
                                     boolean visible, boolean password) {
        if (!focused || !enabled || !editable || !visible || password) return false;
        boolean search = false;
        for (String raw : new String[]{id, hint, description}) {
            if (raw == null || raw.trim().isEmpty()) continue;
            if (!usableLabel(raw)) return false;
            String field = normalize(raw);
            if (needsTapApproval(field) || seriousContext(field) || SECRET_FIELD.matcher(field).find()) return false;
            if (SEARCH_FIELD.matcher(field).find()) search = true;
        }
        return search;
    }

    /** A coordinate can intersect both a clickable row and its clickable child. */
    static final class PointTarget {
        final String path, label;
        final boolean editable, explicitCommit, contextual;
        PointTarget(String path, String label) { this(path, label, false, needsTapApproval(label), contextDependent(label)); }
        PointTarget(String path, String label, boolean editable, boolean explicitCommit, boolean contextual) {
            this.path = path; this.label = label; this.editable = editable;
            this.explicitCommit = explicitCommit; this.contextual = contextual;
        }
    }

    static Decision pointDecision(List<PointTarget> hits, boolean confirmation, String fallback,
                                  boolean fallbackEditable, boolean fallbackCommit, boolean fallbackContextual) {
        if (hits == null || hits.isEmpty()) return Decision.REFUSE;
        PointTarget leaf = null;
        for (PointTarget hit : hits) {
            boolean ancestor = false;
            for (PointTarget other : hits) {
                if (other != hit && other.path.startsWith(hit.path + "/")) { ancestor = true; break; }
            }
            if (!ancestor) {
                if (leaf != null) return Decision.REFUSE;
                leaf = hit;
            }
        }
        if (leaf == null) return Decision.REFUSE;
        boolean editable = leaf.editable || fallbackEditable;
        String label = leaf.label;
        if (!usableLabel(label) && usableLabel(fallback)) label = fallback;
        if (!editable && !usableLabel(label)) return Decision.REFUSE;
        for (PointTarget hit : hits) {
            if (hit == leaf || hit.editable || hit.label == null || hit.label.trim().isEmpty()) continue;
            if (!usableLabel(hit.label)) return Decision.REFUSE;
            // Never tap an input if an enclosing actionable control has a conflicting
            // commit label. Do not prompt for entering the draft itself.
            if (hit.explicitCommit) return editable ? Decision.REFUSE : Decision.APPROVE;
        }
        if (editable) {
            if (!leaf.editable && leaf.explicitCommit) return Decision.REFUSE;
            return Decision.ALLOW; // draft contents are not a button label
        }
        if (leaf.explicitCommit || fallbackCommit || needsTapApproval(label)
                || (confirmation && (leaf.contextual || fallbackContextual || contextDependent(label) || saveControl(label)))) return Decision.APPROVE;
        return Decision.ALLOW;
    }

    static boolean pointHasContextual(List<PointTarget> hits) {
        for (PointTarget hit : hits) if (!hit.editable && hit.contextual) return true;
        return false;
    }
    static boolean approved(String answer, String allow) {
        return answer != null && allow != null && !allow.isEmpty() && allow.equals(answer.trim());
    }
}
