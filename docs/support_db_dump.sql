-- Support Database (customer-support-service). Schema only: the table is created automatically by Hibernate
-- (ddl-auto=update); regenerate this file with ./docs/export-db-dumps.sh once it contains chat messages.
CREATE TABLE public.chat_messages (
    id              character varying(36)  NOT NULL,
    conversation_id character varying(36)  NOT NULL,   -- user id of the client the conversation belongs to
    client_name     character varying(255) NOT NULL,
    sender_id       character varying(255) NOT NULL,
    sender_name     character varying(255) NOT NULL,
    sender_role     character varying(10)  NOT NULL,   -- CLIENT | ADMIN | BOT | AI
    body            character varying(4000) NOT NULL,
    created_at      timestamp(6) with time zone NOT NULL,
    CONSTRAINT chat_messages_pkey PRIMARY KEY (id)
);
CREATE INDEX idx_chat_conversation_time ON public.chat_messages USING btree (conversation_id, created_at);
