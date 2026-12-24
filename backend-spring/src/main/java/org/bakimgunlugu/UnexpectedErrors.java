package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Başka hiçbir yerde karşılanmayan hatalar. Tomcat'e bırakılsaydı hatanın iletisi günlük satırının kendisine yazılırdı;
 * ileti kaydın içeriğini taşıyabilir.
 */
@RestControllerAdvice
@Order
class UnexpectedErrors {
    @ExceptionHandler(RuntimeException.class)
    ProblemDetail handle(RuntimeException error) {
        LoggerFactory.getLogger(UnexpectedErrors.class).error("Beklenmeyen hata", error);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, tr("Sunucuda beklenmeyen bir hata oldu"));
    }
}
