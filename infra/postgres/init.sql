CREATE USER shop WITH PASSWORD 'shop';
CREATE DATABASE shop OWNER shop;

-- База тренажёра закрыта от пользователя shop: в ней лежат флаги и включённые дефекты
CREATE USER trainer WITH PASSWORD 'trainer';
CREATE DATABASE trainer OWNER trainer;
REVOKE CONNECT ON DATABASE trainer FROM PUBLIC;
