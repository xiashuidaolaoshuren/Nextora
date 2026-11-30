# Build for translation, ship English first

The workspace core ships an English interface only, but it is built so Hong Kong Traditional and Simplified Chinese can be added later by writing message catalogs, not by changing code. Every user-visible string comes from a catalog as a whole message with named placeholders, the backend returns codes and enumerated values instead of display text, and dates and numbers use locale-aware formatting. Retrofitting this into an app full of hard-coded strings is slow and error-prone; building it in costs little.

Original job and CV text is never converted between scripts. It is stored unchanged (see the core spec), and quote verification and highlighting compare against that original. Model-written notes follow the interface locale once Chinese exists, but source quotes stay verbatim.

Translating the whole interface is deferred to a milestone after the core works, because it multiplies copy, review and test work for a solo project. The right-to-work statements need careful human review in each language: each must still state every fact it records outright (ADR-0003).
