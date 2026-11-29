-- Where a conversation was started from, for the admin trace view. Recorded when the browser creates
-- it; older conversations stay null. Removed together with the conversation.
ALTER TABLE public.conversations ADD COLUMN client_ip character varying(64);
ALTER TABLE public.conversations ADD COLUMN user_agent character varying(512);
