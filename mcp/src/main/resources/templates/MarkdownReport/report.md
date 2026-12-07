## Summary
{summary}
{#if plan}

## Plan
{plan}
{#if precondition}

Precondition: {precondition}
{/if}
{/if}

## Matches per query
{#for q in queries}
- {q.name}: {q.count}
{#else}
none
{/for}

## Matches per file type
{#for t in fileTypes}
- {t.name}: {t.count}
{#else}
none
{/for}

## Queries without matches or with an error
{#for i in issues}
- {i.query}: {i.reason}
{#else}
none
{/for}

## Java files parsed
{#for f in javaFiles}
- {f}
{#else}
none
{/for}

## Java classes and interfaces
{#for t in types}
- {t.name} ({t.kind})
{#else}
none
{/for}

## Annotations
{#for a in annotations}
- @{a.name}: {a.count}
{#else}
none
{/for}

## Maven dependencies
{#for d in dependencies}
- {d}
{#else}
none
{/for}

## Properties
{#for p in properties}
- {p}
{#else}
none
{/for}

## JSON file
{outputPath}
