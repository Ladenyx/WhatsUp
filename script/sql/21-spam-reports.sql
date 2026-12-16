-- DEC-10 active snapshots and anonymous retention metadata. Included in caller transaction.
-- Active reports retain identity links. Restrict deletion until DEC-10 archival
-- and tombstone creation have been completed in the same server transaction.
CREATE TABLE spam_reports (
    id UUID PRIMARY KEY,
    reporter_user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    reported_user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    conversation_id UUID NOT NULL REFERENCES conversations(id) ON DELETE RESTRICT,
    reason TEXT NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_fingerprint BYTEA NOT NULL,
    review_status TEXT NOT NULL DEFAULT 'PENDING',
    reviewed_by_user_id UUID REFERENCES users(id) ON DELETE RESTRICT,
    reviewed_at TIMESTAMPTZ,
    review_note TEXT,
    CONSTRAINT spam_reports_parties_check CHECK (reporter_user_id <> reported_user_id),
    CONSTRAINT spam_reports_reason_check CHECK (reason ~ '[^[:space:]]'),
    CONSTRAINT spam_reports_fingerprint_check CHECK (octet_length(request_fingerprint) = 32),
    CONSTRAINT spam_reports_review_check CHECK (
        (review_status = 'PENDING' AND reviewed_by_user_id IS NULL AND reviewed_at IS NULL AND review_note IS NULL)
        OR (review_status = 'REVIEWED' AND reviewed_by_user_id IS NOT NULL AND reviewed_at IS NOT NULL
            AND reviewed_at >= received_at AND reviewed_at < received_at + INTERVAL '4320 hours'
            AND review_note IS NOT NULL AND review_note ~ '[^[:space:]]')
    )
);
CREATE INDEX spam_reports_received_idx ON spam_reports (received_at DESC, id);
CREATE INDEX spam_reports_reporter_idx ON spam_reports (reporter_user_id);
CREATE INDEX spam_reports_reported_idx ON spam_reports (reported_user_id, received_at DESC);
CREATE INDEX spam_reports_reviewer_idx ON spam_reports (reviewed_by_user_id);
CREATE INDEX spam_reports_conversation_idx ON spam_reports (conversation_id);

CREATE TABLE spam_report_evidences (
    report_id UUID NOT NULL REFERENCES spam_reports(id) ON DELETE CASCADE,
    source_message_id UUID NOT NULL,
    sender_user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    message_created_at TIMESTAMPTZ NOT NULL,
    content_plain TEXT NOT NULL,
    is_selected BOOLEAN NOT NULL,
    is_context BOOLEAN NOT NULL,
    display_order INTEGER NOT NULL,
    PRIMARY KEY (report_id, source_message_id),
    CONSTRAINT spam_report_evidences_order_uq UNIQUE (report_id, display_order),
    CONSTRAINT spam_report_evidences_labels_check CHECK (is_selected OR is_context),
    CONSTRAINT spam_report_evidences_order_check CHECK (display_order > 0)
);
CREATE INDEX spam_report_evidences_sender_idx ON spam_report_evidences (sender_user_id);
COMMENT ON COLUMN spam_report_evidences.source_message_id IS
    'Snapshot identifier, deliberately not an FK to live messages; retained until report archival.';

-- Independent metadata stores: no mapping back to original reports/accounts.
CREATE TABLE spam_report_archives (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    received_on DATE NOT NULL,
    reviewed_on DATE,
    archived_on DATE NOT NULL,
    review_status TEXT NOT NULL,
    selected_count INTEGER NOT NULL,
    context_count INTEGER NOT NULL,
    overlap_count INTEGER NOT NULL,
    evidence_count INTEGER NOT NULL,
    CONSTRAINT spam_report_archives_counts_check CHECK (
        selected_count BETWEEN 1 AND 20 AND context_count BETWEEN 0 AND 30
        AND overlap_count BETWEEN 0 AND LEAST(selected_count, context_count)
        AND evidence_count = selected_count + context_count - overlap_count
    ),
    CONSTRAINT spam_report_archives_dates_check CHECK (
        archived_on >= received_on AND (reviewed_on IS NULL OR reviewed_on BETWEEN received_on AND archived_on)
    ),
    CONSTRAINT spam_report_archives_review_check CHECK (
        (review_status = 'PENDING' AND reviewed_on IS NULL)
        OR (review_status = 'REVIEWED' AND reviewed_on IS NOT NULL)
    )
);

CREATE TABLE spam_report_request_tombstones (
    request_digest BYTEA PRIMARY KEY,
    CONSTRAINT spam_report_request_tombstones_digest_check CHECK (octet_length(request_digest) = 32)
);

COMMENT ON TABLE spam_report_archives IS
    'DEC-10 anonymous metadata: new ID and day precision only; no original report or identity mapping.';
COMMENT ON TABLE spam_report_request_tombstones IS
    'DEC-10 retry guard: SHA-256(domain UTF-8 || 0x00 || UUID bytes), without payload or archive mapping.';
