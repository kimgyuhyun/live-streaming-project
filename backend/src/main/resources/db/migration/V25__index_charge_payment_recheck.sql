CREATE INDEX ix_charge_payment_recheck ON charge_payment (status, last_checked_at);
