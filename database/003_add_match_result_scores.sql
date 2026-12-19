-- Chạy một lần cho database đã được tạo trước khi lịch sử đấu lưu tỉ số.
-- MySQL 8.0.16+; không xóa hoặc thay đổi dữ liệu hiện có.
USE penalty_game;

ALTER TABLE match_results
  ADD COLUMN score_slot1 TINYINT UNSIGNED NOT NULL DEFAULT 0 AFTER winner_slot,
  ADD COLUMN score_slot2 TINYINT UNSIGNED NOT NULL DEFAULT 0 AFTER score_slot1;
