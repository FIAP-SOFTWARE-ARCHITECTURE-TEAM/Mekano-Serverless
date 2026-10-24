-- Contrato de banco consumido pela Lambda.
--
-- Ajuste somente este SELECT ao schema real do Mekano-API.
--
-- A Function espera:
-- customer_id  UUID
-- cpf          VARCHAR(11)
-- display_name VARCHAR
-- status       VARCHAR
-- roles        TEXT[]

CREATE OR REPLACE VIEW auth_customer_view AS
SELECT
    c.uuid                                        AS customer_id,
    regexp_replace(c.cpf, '\D', '', 'g')         AS cpf,
    c.nome                                        AS display_name,
    c.status                                      AS status,
    ARRAY['cliente']::TEXT[]                      AS roles
FROM clientes c;
