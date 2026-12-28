-- Kişinin paketi. Satırı olmayan ücretsiz paketedir. ends boşsa süresizdir. trial_at: deneme süresi bir kez kullanılır.
CREATE TABLE server_plan (person TEXT PRIMARY KEY, plan TEXT NOT NULL, trial INTEGER NOT NULL, ends BIGINT, trial_at BIGINT);
-- Bize maliyeti olan servislerin aylık kullanımı; paketi alan kişiye, yani günlüğün sahibine yazılır.
CREATE TABLE server_usage (person TEXT NOT NULL, service TEXT NOT NULL, used_month TEXT NOT NULL, used INTEGER NOT NULL, PRIMARY KEY (person, service, used_month));
