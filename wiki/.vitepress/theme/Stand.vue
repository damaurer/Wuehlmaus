<script setup lang="ts">
import { useData, withBase } from 'vitepress'

// Im Seitenkopf: "stand: geplant" (Vorgabe), "teilweise", "fertig" oder "ohne".
const { frontmatter } = useData()
</script>

<template>
  <p v-if="(frontmatter.stand ?? 'geplant') === 'geplant'" class="stand">
    <strong>Geplant.</strong> Diese Seite beschreibt, wie es werden soll. Es gibt noch keine
    lauffähige Version, und Einzelheiten können sich ändern.
    <a :href="withBase('/hintergrund/stand')">Stand des Projekts</a>
  </p>
  <p v-else-if="frontmatter.stand === 'teilweise'" class="stand">
    <strong>Teilweise verfügbar.</strong> Was noch fehlt, ist auf dieser Seite als geplant
    gekennzeichnet.
  </p>
</template>

<style scoped>
.stand {
  margin: 0 0 32px;
  padding: 12px 16px;
  border: 1px solid var(--vp-c-divider);
  border-radius: 8px;
  background: var(--vp-c-bg-soft);
  color: var(--vp-c-text-2);
  font-size: 14px;
  line-height: 1.6;
}
.stand strong {
  color: var(--vp-c-text-1);
}
.stand a {
  color: var(--vp-c-brand-1);
  text-decoration: underline;
  text-underline-offset: 2px;
}
</style>
