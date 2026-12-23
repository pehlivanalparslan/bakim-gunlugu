CREATE TABLE IF NOT EXISTS entry (
    id TEXT PRIMARY KEY,
    type TEXT NOT NULL CHECK (type IN ('fingerstick', 'meal', 'insulin')),
    effective_at TEXT NOT NULL,
    received_at TEXT NOT NULL,
    glucose_mg_dl INTEGER,
    meal_name TEXT,
    carbs_g REAL,
    units REAL,
    CHECK ((type = 'fingerstick') = (glucose_mg_dl IS NOT NULL)),
    CHECK ((type = 'meal') = (meal_name IS NOT NULL)),
    CHECK (type = 'meal' OR carbs_g IS NULL),
    CHECK ((type = 'insulin') = (units IS NOT NULL))
);
