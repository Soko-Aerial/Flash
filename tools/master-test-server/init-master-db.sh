#!/bin/sh
# Runs once, when ./pgdata is empty: the master's own role and database (MASTER-MULTITENANT-PLAN §7.2). The role may
# create databases and roles (one per organisation) and is not a superuser. Only the master's role may connect to its
# database (found on the test server 2026-12-09, ERROR-1139).
set -eu
psql -v ON_ERROR_STOP=1 --username postgres --dbname postgres <<'SQL'
\set pw `tr -d '\r\n' < /run/flash/master-db.password`
CREATE ROLE flash_master LOGIN CREATEDB CREATEROLE NOSUPERUSER PASSWORD :'pw';
CREATE DATABASE flash_master OWNER flash_master ENCODING 'UTF8';
-- PostgreSQL lets every role connect to a new database. Only the master's role belongs in flash_master, and no Flash role
-- uses the maintenance database; organisation databases are closed by the master itself (TenantDatabases.ensure).
REVOKE CONNECT, TEMPORARY ON DATABASE flash_master FROM PUBLIC;
REVOKE CONNECT, TEMPORARY ON DATABASE postgres FROM PUBLIC;
SQL
