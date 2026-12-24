package org.bakimgunlugu.community;

import static org.bakimgunlugu.community.Texts.tr;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** Kullanıcıya gösterilen ret. `code` çeviri içindir; metin Türkçedir. */
class Refusal extends ErrorResponseException {
    Refusal(HttpStatus status, String code, String message) {
        super(status, detail(status, code, message), null);
    }

    static Refusal invalid(String code, String message) {
        return new Refusal(HttpStatus.BAD_REQUEST, code, message);
    }

    static Refusal forbidden(String code, String message) {
        return new Refusal(HttpStatus.FORBIDDEN, code, message);
    }

    static Refusal missing() {
        return new Refusal(HttpStatus.NOT_FOUND, "missing", tr("Bu içerik yok veya artık görünmüyor"));
    }

    private static ProblemDetail detail(HttpStatus status, String code, String message) {
        var detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setProperty("code", code);
        return detail;
    }
}
