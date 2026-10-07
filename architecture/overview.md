# System Overview

The **Warehouse Fulfillment Platform** is a warehouse management and fulfillment system: sellers store inventory in a warehouse and create fulfillment orders after selling on external marketplaces (Amazon, Etsy, Shopify, ...); warehouse staff receive, inspect, store, pick, pack and ship. It is not a marketplace; payments, buyer accounts and accounting are out of scope.

Domain terms (Seller, Buyer, Product, Inbound Shipment, Package, Inventory, Fulfillment Order, Task) and core business rules are defined in the glossary in [`CLAUDE.md`](../CLAUDE.md#domain-glossary-and-core-business-rules).

## System context

```mermaid
flowchart LR
    seller([Seller])
    worker([Warehouse Worker])
    manager([Warehouse Manager])
    admin([Admin])
    buyer([Buyer<br/>recipient only, no login])
    carrier([Carrier<br/>UPS, FedEx, ...])
    marketplace([External marketplaces<br/>Amazon, Etsy, Shopify])

    subgraph platform[Warehouse Fulfillment Platform]
        spa[Web application<br/>React SPA<br/>ADR-0010]
        idp[Identity provider<br/>Keycloak, OIDC<br/>ADR-0008]
        gw[API Gateway<br/>Spring Cloud Gateway<br/>ADR-0009]
        services[[Domain services<br/>defined in phase 2<br/>ADR-0004]]
        broker[(Message broker<br/>Kafka<br/>ADR-0005 / 0006)]
        dbs[(PostgreSQL<br/>one database per service<br/>ADR-0007)]
        s3[(Object storage<br/>S3 API, MinIO locally<br/>ADR-0011)]
    end

    seller --> spa
    worker --> spa
    manager --> spa
    admin --> spa
    seller -. sells on .-> marketplace
    worker -. hands parcels to .-> carrier

    spa -- login, OIDC + PKCE --> idp
    spa -- REST /api/v1, Bearer JWT --> gw
    gw -- validates JWT via JWKS --> idp
    gw -- REST --> services
    services -- publish / consume events --> broker
    services -- own data --> dbs
    services -- attachments --> s3
    carrier -. delivers parcel .-> buyer
```

Notes:
- Marketplace integrations are roadmap items: in v1 sellers create fulfillment orders themselves. There is **no automated carrier integration** in v1 either: staff enter the carrier and tracking number manually (product owner decision).
- Services call each other synchronously only where an immediate answer is required (at most one hop); everything else flows through events (ADR-0005).
- Each service validates the JWT itself (ADR-0008). Logs, traces and health checks follow ADR-0012.

## Local runtime

All components run in Docker Compose on one laptop, with profiles so only the needed services are started (ADR-0014).

```mermaid
flowchart TB
    subgraph host[Developer laptop]
        vite[Vite dev server<br/>frontend]
        ide[Service under development<br/>run from IDE / mvnw]
        subgraph compose[Docker Compose]
            gw2[gateway]
            svc[other services<br/>per profile]
            pg[(postgres)]
            kafka[(kafka)]
            kc[keycloak]
            sw[(minio)]
            obs[observability stack<br/>optional profile]
        end
    end
    vite -- /api proxy --> gw2
    gw2 --> svc
    gw2 --> ide
    svc --> pg & kafka & sw
    ide --> pg & kafka & sw
    gw2 -. JWKS .-> kc
```

## Decision index

See [`adr/`](adr/) and the list in [`README.md`](README.md). API rules are in [`api-conventions.md`](api-conventions.md).
