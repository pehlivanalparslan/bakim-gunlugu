package org.bakimgunlugu.community;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Topluluk ayrı bir sunucudur: kendi hesapları ve veritabanı vardır, ailelerin günlüğüne bağlanmaz. */
@SpringBootApplication
@EnableScheduling
class CommunityApplication {
    public static void main(String[] args) {
        SpringApplication.run(CommunityApplication.class, args);
    }
}
