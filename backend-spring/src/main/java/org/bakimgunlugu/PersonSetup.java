package org.bakimgunlugu;

import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Denetleyicilerdeki `Person` ve `People.Account` parametresini PersonFilter'ın (veya DiaryFilter'ın) bulduğu kişiyle doldurur; giriş yoksa null. */
@Configuration
class PersonSetup implements WebMvcConfigurer {
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return parameter.getParameterType() == Person.class || parameter.getParameterType() == People.Account.class;
            }

            @Override
            public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container, NativeWebRequest request, WebDataBinderFactory binder) {
                return request.getAttribute(parameter.getParameterType() == Person.class ? PersonFilter.PERSON : DiaryFilter.ACCOUNT, RequestAttributes.SCOPE_REQUEST);
            }
        });
    }
}
