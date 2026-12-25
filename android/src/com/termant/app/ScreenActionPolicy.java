package com.termant.app;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Conservative hints for actions that must be approved, not a complete classifier. */
final class ScreenActionPolicy {
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{M}\\p{N}])(?:send|submit|post|publish|share|upload|"
            + "call|dial|pay|payment|purchase|buy|order|book|transfer|delete|remove|erase|"
            + "clear|confirm|allow|grant|install|uninstall|subscribe|unsubscribe|save|reply|"
            + "forward|accept|agree|continue|next|ok|yes|proceed|reset|format|logout|"
            + "revoke|disable|block|discard|archive|disconnect|apply|sign\\s*in|log\\s*in|"
            + "sign\\s*out|log\\s*out|भेजो|भेजें|भेजना|भेज|भेजिए|हटाओ|हटाएं|हटाएँ|"
            + "मिटाओ|मिटाएं|मिटाएँ|डिलीट|सबमिट|भुगतान|खरीदो|खरीदें|कॉल|अनुमति|स्वीकार|हाँ|हां|"
            + "bhejo|bhejna|hatao|bhej|bhejiye)(?:$|[^\\p{L}\\p{M}\\p{N}])");

    private ScreenActionPolicy() { }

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
