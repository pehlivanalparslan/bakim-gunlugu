package org.bakimgunlugu;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/** Kayıtlara dokunan her şey seçili günlüğün bağlantısını kullanır; yalnız oturumlar ve günlüklerin listesi sunucununkini. */
@Configuration
class DiaryConnections {
    @Bean
    static JdbcClient diaryClient(DiaryDataSource.Holder diary) {
        return JdbcClient.create(diary.source());
    }

    @Bean
    static PlatformTransactionManager transactionManager(DiaryDataSource.Holder diary) {
        return new JdbcTransactionManager(diary.source());
    }

    @Bean
    @Primary
    static TransactionTemplate transactionTemplate(PlatformTransactionManager manager) {
        return new TransactionTemplate(manager);
    }

    /** Oturum, istek daha bir günlüğe yönlenmeden okunur. */
    @Bean
    @Qualifier("springSessionTransactionOperations")
    static TransactionOperations springSessionTransactionOperations(DataSource main) {
        var own = new TransactionTemplate(new JdbcTransactionManager(main));
        own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return own;
    }
}
