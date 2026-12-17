\set ON_ERROR_STOP on
BEGIN;
CREATE TABLE IF NOT EXISTS conversation_receipt_states (
    conversation_id UUID NOT NULL,
    user_id UUID NOT NULL,
    last_delivered_at TIMESTAMPTZ,
    last_delivered_message_id UUID REFERENCES messages(id) ON DELETE SET NULL,
    last_read_at TIMESTAMPTZ,
    last_read_message_id UUID REFERENCES messages(id) ON DELETE SET NULL,
    PRIMARY KEY (conversation_id, user_id),
    FOREIGN KEY (conversation_id, user_id)
        REFERENCES conversation_members(conversation_id, user_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS message_reactions (
    message_id UUID NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    emoji TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (message_id, user_id),
    CONSTRAINT message_reactions_emoji_check CHECK (emoji IN ('👍', '❤️', '😂', '😮', '😢', '😡'))
);
CREATE INDEX IF NOT EXISTS message_reactions_message_idx ON message_reactions (message_id, created_at);

CREATE OR REPLACE FUNCTION clear_reactions_on_recall() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM message_reactions WHERE message_id = NEW.id;
    RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER messages_recall_reactions_trigger
    AFTER UPDATE OF recalled_at ON messages FOR EACH ROW
    WHEN (NEW.recalled_at IS NOT NULL) EXECUTE FUNCTION clear_reactions_on_recall();
COMMIT;
