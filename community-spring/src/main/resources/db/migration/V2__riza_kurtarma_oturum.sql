-- Üyenin kabul ettiği metinlerin sürümü ve zamanı: açık rızanın alındığı gösterilebilsin.
ALTER TABLE member ADD COLUMN texts_version TEXT NOT NULL DEFAULT '';
ALTER TABLE member ADD COLUMN consented_at BIGINT NOT NULL DEFAULT 0;
-- E-posta sorulmadığı için unutulan şifre bu kodla yenilenir. Kodun yalnız özeti saklanır.
ALTER TABLE member ADD COLUMN recovery_hash TEXT;
-- Şifre yenilenince artar; eski oturumlar geçersiz olur.
ALTER TABLE member ADD COLUMN session_version INTEGER NOT NULL DEFAULT 0;

-- Aynı anda gelen iki istek aynı bildirimi veya itirazı iki kez eklemesin.
CREATE UNIQUE INDEX report_once ON report (post_id, reporter_id) WHERE decided_at IS NULL AND reason <> 'appeal';
CREATE UNIQUE INDEX appeal_once ON report (post_id) WHERE reason = 'appeal';

-- Spring Session'ın tabloları; yalnız "kalici" profilinde kullanılır.
CREATE TABLE SPRING_SESSION (
    PRIMARY_ID CHAR(36) NOT NULL PRIMARY KEY,
    SESSION_ID CHAR(36) NOT NULL,
    CREATION_TIME BIGINT NOT NULL,
    LAST_ACCESS_TIME BIGINT NOT NULL,
    MAX_INACTIVE_INTERVAL INT NOT NULL,
    EXPIRY_TIME BIGINT NOT NULL,
    PRINCIPAL_NAME VARCHAR(100)
);
CREATE UNIQUE INDEX SPRING_SESSION_IX1 ON SPRING_SESSION (SESSION_ID);
CREATE INDEX SPRING_SESSION_IX2 ON SPRING_SESSION (EXPIRY_TIME);
CREATE INDEX SPRING_SESSION_IX3 ON SPRING_SESSION (PRINCIPAL_NAME);
CREATE TABLE SPRING_SESSION_ATTRIBUTES (
    SESSION_PRIMARY_ID CHAR(36) NOT NULL REFERENCES SPRING_SESSION (PRIMARY_ID) ON DELETE CASCADE,
    ATTRIBUTE_NAME VARCHAR(200) NOT NULL,
    ATTRIBUTE_BYTES ${blob} NOT NULL,
    PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME)
);
