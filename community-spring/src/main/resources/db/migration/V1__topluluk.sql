-- Burada günlükten gelen hiçbir alan yoktur. Tanı, şeker, doz, gerçek ad, e-posta ve telefon sorulmaz ve saklanmaz.
CREATE TABLE member (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    name_key TEXT NOT NULL UNIQUE,
    password_hash TEXT,
    failures INTEGER NOT NULL DEFAULT 0,
    blocked_until BIGINT NOT NULL DEFAULT 0,
    -- Doğum tarihi yerine yalnız 18 yaşın dolduğu gün; geçmişteyse herkeste aynı değer yazılır.
    adult_from TEXT NOT NULL,
    moderator INTEGER NOT NULL DEFAULT 0,
    joined_at BIGINT NOT NULL,
    suspended_until BIGINT NOT NULL DEFAULT 0,
    suspended_reason TEXT
);

-- kind: question, answer, message. state: visible, hidden (inceleme bekliyor), removed (denetçi kaldırdı).
CREATE TABLE post (
    id TEXT PRIMARY KEY,
    kind TEXT NOT NULL,
    space TEXT NOT NULL,
    question_id TEXT,
    author_id TEXT,
    topic TEXT,
    title TEXT,
    body TEXT NOT NULL,
    created_at BIGINT NOT NULL,
    state TEXT NOT NULL DEFAULT 'visible',
    decided_at BIGINT,
    reason TEXT,
    urgent INTEGER NOT NULL DEFAULT 0,
    dose INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX post_space ON post (space, kind, created_at);
CREATE INDEX post_question ON post (question_id);
CREATE INDEX post_author ON post (author_id);

-- copy: içerik sonradan silinse de bildirimin incelenebilmesi için; karardan 90 gün sonra silinir.
CREATE TABLE report (
    id TEXT PRIMARY KEY,
    post_id TEXT,
    member_id TEXT,
    reporter_id TEXT,
    space TEXT NOT NULL,
    reason TEXT NOT NULL,
    note TEXT,
    copy TEXT,
    created_at BIGINT NOT NULL,
    decided_at BIGINT
);
CREATE INDEX report_open ON report (decided_at, created_at);

CREATE TABLE block (
    blocker_id TEXT NOT NULL,
    blocked_id TEXT NOT NULL,
    PRIMARY KEY (blocker_id, blocked_id)
);

-- Sohbet yalnız nöbette denetçi varken yazmaya açıktır.
CREATE TABLE duty (
    member_id TEXT PRIMARY KEY,
    seen_at BIGINT NOT NULL
);

CREATE TABLE meeting (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    about TEXT NOT NULL,
    starts_at BIGINT NOT NULL,
    state TEXT NOT NULL,
    moderator_seen_at BIGINT
);
CREATE TABLE meeting_removed (
    meeting_id TEXT NOT NULL,
    member_id TEXT NOT NULL,
    PRIMARY KEY (meeting_id, member_id)
);

CREATE TABLE decision (
    id TEXT PRIMARY KEY,
    at BIGINT NOT NULL,
    moderator TEXT NOT NULL,
    action TEXT NOT NULL,
    person TEXT,
    about TEXT,
    reason TEXT
);
