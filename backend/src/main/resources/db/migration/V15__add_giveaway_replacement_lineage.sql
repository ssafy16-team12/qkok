-- Redis 장애 뒤 대체 경품(OPS-02, SPEC 6.5·10.1·16.12).
-- replaces_giveaway_id: 이 경품이 대신하는 진행 중이던 선착순. 같은 원래 경품의 대체 경품은 하나뿐이라 재실행해도 다시 만들지 않는다.
-- lineage_id: 원래 경품 계열의 첫 경품 ID. 같은 계열에서 이미 당첨된 사용자는 대체 경품에서 다시 당첨되지 않는다(16.3).
ALTER TABLE giveaways ADD COLUMN replaces_giveaway_id BIGINT UNIQUE REFERENCES giveaways (id);
ALTER TABLE giveaways ADD COLUMN lineage_id BIGINT REFERENCES giveaways (id);
ALTER TABLE giveaways ADD CONSTRAINT ck_giveaways_replacement_lineage
    CHECK ((replaces_giveaway_id IS NULL) = (lineage_id IS NULL));
