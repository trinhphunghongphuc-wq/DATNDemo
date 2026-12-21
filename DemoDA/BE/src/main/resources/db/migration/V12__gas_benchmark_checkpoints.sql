-- Only checkpoint metadata and signed transaction hashes. No private keys.
CREATE TABLE IF NOT EXISTS ct_gas_job (
  slot integer PRIMARY KEY, run_id varchar(36) UNIQUE NOT NULL,
  n integer NOT NULL, reps integer NOT NULL, done integer NOT NULL DEFAULT 0,
  state varchar(12) NOT NULL, owner_id varchar(36) NOT NULL,
  touched timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
  payload text, salts text, config text, next_nonce text);

CREATE TABLE IF NOT EXISTS ct_gas_window (
  run_id varchar(36) NOT NULL, pos integer NOT NULL, first_nonce text NOT NULL,
  price text NOT NULL, hashes text NOT NULL, gas text, PRIMARY KEY(run_id,pos));
