// SuperAgent UI — model provider data shared by other pages (API keys, supported models).
// Classic script sharing one global scope with the others; index.html loads them in order.
"use strict";

Object.assign(api, {
  listProviders: () => fetch("/api/v1/providers").then(r => r.json()),
  providerCatalog: () => fetch("/api/v1/providers/catalog").then(r => r.json()),
});
