package org.bakimgunlugu;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.Scope;
import org.springframework.stereotype.Component;

/** @see DiaryScoped */
@Component
class DiaryScope implements Scope, BeanFactoryPostProcessor {
    static final String NAME = "gunluk";
    /** Bellekte tutulan günlük sayısı; en uzun süredir açılmayan bırakılır ve gerekince veritabanından yeniden okunur. */
    private static final int OPEN = 50;

    private final Map<String, Map<String, Object>> diaries = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Map<String, Object>> eldest) {
            return size() > OPEN;
        }
    };
    private ConfigurableListableBeanFactory beans;

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beans) {
        this.beans = beans;
        beans.registerScope(NAME, this);
    }

    @Override
    public Object get(String name, ObjectFactory<?> factory) {
        var diary = beans.getBean(CurrentDiary.class).id();
        Map<String, Object> made;
        synchronized (diaries) {
            made = diaries.computeIfAbsent(diary, id -> new ConcurrentHashMap<>());
        }
        var known = made.get(name);
        if (known != null) return known;
        // Aynı günlüğün nesnesi bir kez kurulur; öteki günlükler beklemez. Kurulurken başka nesneler de istenebilir.
        synchronized (made) {
            var bean = made.get(name);
            if (bean == null) made.put(name, bean = factory.getObject());
            return bean;
        }
    }

    void forget(String diary) {
        synchronized (diaries) {
            diaries.remove(diary);
        }
    }

    @Override
    public Object remove(String name) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void registerDestructionCallback(String name, Runnable callback) {
        // Bu nesnelerin kapatılacak bir şeyi yoktur.
    }
}
