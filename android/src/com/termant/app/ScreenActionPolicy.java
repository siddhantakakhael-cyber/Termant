package com.termant.app;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Conservative hints for actions that must be approved, not a complete classifier. */
final class ScreenActionPolicy {
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{M}\\p{N}])(?:send|submit|post|publish|share|upload|"
            + "call|dial|pay|payment|purchase|buy|order|book|transfer|delete|remove|erase|"
            + "clear\\s+(?:all|data|history|storage)|confirm|allow|grant|install|uninstall|subscribe|unsubscribe|"
            + "save\\s+(?:changes|account|password|payment)|reply|"
            + "forward|accept|agree|reset|format|logout|"
            + "revoke|disable|block|discard|archive|disconnect|apply|sign\\s*in|log\\s*in|"
            + "sign\\s*out|log\\s*out|भेजो|भेजें|भेजना|भेज|भेजिए|हटाओ|हटाएं|हटाएँ|"
            + "मिटाओ|मिटाएं|मिटाएँ|डिलीट|सबमिट|भुगतान|खरीदो|खरीदें|कॉल|अनुमति|स्वीकार|"
            + "bhejo|bhejna|hatao|bhej|bhejiye)(?:$|[^\\p{L}\\p{M}\\p{N}])");

    private static final Pattern CONTEXTUAL = Pattern.compile(
            "(?iu)^\\s*(?:next|continue|ok|okay|yes|proceed|save|clear|अगला|आगे|ठीक|हाँ|हां|सहेजें)\\s*$");
    private static final Pattern HIGH_RISK_CONTEXT = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{M}\\p{N}])(?:delete|remove|erase|reset|format|clear\\s+(?:all|data|history|storage)|pay|payment|purchase|buy|"
            + "transfer|send|submit|publish|share|upload|call|install|uninstall|permission|password|account|"
            + "security|permanent(?:ly)?|irreversible|मिटाओ|मिटाएं|हटाओ|हटाएं|डिलीट|भेज|भेजें|भुगतान|"
            + "अनुमति|पासवर्ड|खाता)(?:$|[^\\p{L}\\p{M}\\p{N}])");

    // The IME Enter action is unlabeled by Android; only clearly marked search fields
    // can use it without approval. A label is a heuristic, not proof of safety.
    private static final Pattern SEARCH_FIELD = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{M}\\p{N}])(?:search|खोज|खोजें|खोजो|खोजना)(?:$|[^\\p{L}\\p{M}\\p{N}])");
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{M}\\p{N}])(?:password|passcode|pin|otp|पासवर्ड|पिन|ओटीपी)(?:$|[^\\p{L}\\p{M}\\p{N}])");

    private ScreenActionPolicy() { }

    /** Ambiguous or potentially serious Enter remains subject to approval. */
    static boolean needsEnterApproval(String id, String hint, String description,
                                      boolean focused, boolean enabled, boolean editable,
                                      boolean visible, boolean password, boolean seriousScreen) {
        if (!focused || !enabled || !editable || !visible || password || seriousScreen) return true;
        boolean search = false;
        for (String raw : new String[]{id, hint, description}) {
            if (raw == null || raw.trim().isEmpty()) continue;
            String field = Normalizer.normalize(raw, Normalizer.Form.NFKC);
            if (needsTapApproval(field) || seriousContext(field) || SECRET_FIELD.matcher(field).find()) return true;
            if (SEARCH_FIELD.matcher(field).find()) search = true;
        }
        return !search;
    }

    static boolean contextDependent(String label) {
        return label != null && CONTEXTUAL.matcher(Normalizer.normalize(label, Normalizer.Form.NFKC)).matches();
    }

    static boolean seriousContext(String label) {
        return label != null && HIGH_RISK_CONTEXT.matcher(Normalizer.normalize(label, Normalizer.Form.NFKC)).find();
    }

    /** Only one clearly identified actionable element is enough to treat a point as routine. */
    static boolean needsPointApproval(java.util.List<String> labels, boolean seriousContext) {
        return labels == null || labels.size() != 1 || needsTapApproval(labels.get(0))
                || (contextDependent(labels.get(0)) && seriousContext);
    }

    /** A coordinate can intersect both a clickable row and its clickable child. */
    static final class PointTarget {
        final String path, label;
        PointTarget(String path, String label) { this.path = path; this.label = label; }
    }

    static boolean pointNeedsApproval(java.util.List<PointTarget> hits, boolean seriousContext) {
        if (hits == null || hits.isEmpty()) return true;
        PointTarget leaf = null;
        for (PointTarget hit : hits) {
            boolean ancestor = false;
            for (PointTarget other : hits) {
                if (other != hit && other.path.startsWith(hit.path + "/")) { ancestor = true; break; }
            }
            if (!ancestor) {
                if (leaf != null) return true; // separate overlapping controls remain ambiguous
                leaf = hit;
            }
        }
        if (leaf == null || needsTapApproval(leaf.label)) return true;
        for (PointTarget hit : hits) {
            // A blank container is not itself an unknown child. Every named
            // ancestor still contributes safety information.
            if (hit.label == null || hit.label.trim().isEmpty()) continue;
            if (needsTapApproval(hit.label) || (seriousContext && contextDependent(hit.label))) return true;
        }
        return false;
    }

    static boolean pointHasContextual(java.util.List<PointTarget> hits) {
        for (PointTarget hit : hits) if (contextDependent(hit.label)) return true;
        return false;
    }

    /** Unknown labels require approval; benign labels are not a proof of safety. */
    static boolean needsTapApproval(String label) {
        if (label == null || label.trim().isEmpty()) return true;
        if (label.length() > 200) return true;
        String normalized = Normalizer.normalize(label, Normalizer.Form.NFKC);
        for (int i = 0; i < normalized.length(); i++) {
            char ch = normalized.charAt(i);
            if (Character.isISOControl(ch) || Character.getType(ch) == Character.FORMAT) return true;
        }
        return SENSITIVE.matcher(normalized).find();
    }

    static boolean approved(String answer, String allow) {
        return answer != null && allow != null && !allow.isEmpty() && allow.equals(answer.trim());
    }
}
