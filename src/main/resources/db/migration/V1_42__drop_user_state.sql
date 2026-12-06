-- The user state goes. Accounts, their roles and whether they are enabled are managed in Medlemskap (Keycloak's
-- enabled flag is the truth); Spexregister only links a user to their spexare.

-- Its history goes with it: Envers could no longer read a state back, so those revisions could not be shown.
DELETE FROM revchanges WHERE entityname = 'nu.fgv.register.server.user.state.State';
DROP TABLE IF EXISTS state_audit;

ALTER TABLE user DROP FOREIGN KEY FK_USER_ON_STATE;
ALTER TABLE user DROP COLUMN state_id;
ALTER TABLE user_audit DROP COLUMN state_id;

DROP TABLE state;

-- A user's import fingerprint included the state; forget it so the next import updates the user instead of keeping it
-- as changed by hand.
UPDATE import_key SET record_version = NULL WHERE record_kind = 'USER';
