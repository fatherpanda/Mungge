-- Phase 2-B: KOReader 진행률 동기화용 문서 해시(partial MD5 등) 컬럼 추가
ALTER TABLE chapters ADD COLUMN koreader_hash TEXT;
CREATE INDEX IF NOT EXISTS idx_chapters_koreader_hash ON chapters(koreader_hash);
