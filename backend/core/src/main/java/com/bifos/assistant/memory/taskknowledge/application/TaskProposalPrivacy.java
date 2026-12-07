package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.user.domain.AppUser;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class TaskProposalPrivacy {
    private static final Pattern CARD_SHAPE = Pattern.compile("(?<!\\d)(?:\\d{4}[- ]?){3}\\d{4}(?!\\d)");
    private static final Pattern ADDRESS = Pattern.compile("[가-힣0-9]+(?:동|읍|면|리)\\s+[0-9]+(?:-[0-9]+)?\\s*(?:번지|번길|호)");
    private static final Pattern ORDER = Pattern.compile(
        "(?:주문|운송장)\\s*(?:번호|번호는|번호가|#)\\s*[:=#]?\\s*(?=[A-Z0-9-]*[0-9])[A-Z0-9-]{6,}",
        Pattern.CASE_INSENSITIVE);
    private final SavedLogins logins;


    boolean containsPrivateData(AppUser user, String content) {
        String normalized = normalize(content);
        return PlaybookFormat.containsPrivateData(normalized) || CARD_SHAPE.matcher(normalized).find()
            || ADDRESS.matcher(normalized).find() || ORDER.matcher(normalized).find()
            || contains(normalized, user.displayName()) || contains(normalized, user.email())
            || logins.containsAccount(user.id(), content);
    }


    private static String normalize(String content) {
        return Normalizer.normalize(content, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT)
            .replaceAll("(?U)\\s+", " ");
    }


    private static boolean contains(String normalized, String value) {
        return value != null && !value.isBlank() && normalized.contains(normalize(value));
    }
}
