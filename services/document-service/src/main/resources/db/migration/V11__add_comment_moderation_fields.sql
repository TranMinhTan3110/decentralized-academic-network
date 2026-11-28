-- ==============================================================================
-- V11: ADD PHOBERT COMMENT MODERATION COLUMNS TO DOCUMENT_COMMENTS
-- ==============================================================================

ALTER TABLE document_comments
    ADD COLUMN IF NOT EXISTS moderation_label VARCHAR(40) DEFAULT 'NORMAL_NEUTRAL',
    ADD COLUMN IF NOT EXISTS moderation_score DOUBLE PRECISION DEFAULT 0.95,
    ADD COLUMN IF NOT EXISTS is_flagged BOOLEAN DEFAULT FALSE;
