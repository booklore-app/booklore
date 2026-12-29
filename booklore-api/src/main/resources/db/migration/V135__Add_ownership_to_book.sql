-- Physical books can be tracked as owned, lent out, borrowed, wished for, or gone.
-- The status belongs to the book itself (one physical copy), so it is shared by every user.
ALTER TABLE book
    ADD COLUMN ownership_status   VARCHAR(20)  NULL,
    ADD COLUMN ownership_person   VARCHAR(255) NULL,
    ADD COLUMN ownership_since    DATE         NULL,
    ADD COLUMN ownership_due_back DATE         NULL;

-- Existing physical books are assumed to be on the shelf
UPDATE book
SET ownership_status = 'OWNED'
WHERE is_physical = 1;
