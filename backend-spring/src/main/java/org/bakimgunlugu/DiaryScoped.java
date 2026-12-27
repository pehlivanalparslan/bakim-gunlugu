package org.bakimgunlugu;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;

/** Her günlük için ayrı nesne. Bellekte günlüğe ait bir şey (kayıt, anahtar) tutan her bileşen böyle işaretlenir. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Scope(scopeName = DiaryScope.NAME, proxyMode = ScopedProxyMode.TARGET_CLASS)
@interface DiaryScoped {}
