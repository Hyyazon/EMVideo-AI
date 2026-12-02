<template>
  <span class="brand">
    <span class="brand__icon" aria-hidden="true"></span>
    <span>EMVideo<span class="brand__accent"> AI</span></span>
  </span>
</template>

<style scoped>
.brand {
  display: inline-flex;
  align-items: center;
  gap: 0.65rem;
  color: var(--text);
  font-size: 1.06rem;
  font-weight: 750;
  letter-spacing: -0.025em;
}

.brand__icon {
  display: grid;
  width: 2rem;
  height: 2rem;
  place-items: center;
  border-radius: 0.55rem;
  background: var(--accent);
}

.brand__icon::after {
  width: 0;
  height: 0;
  margin-left: 0.14rem;
  border-top: 0.34rem solid transparent;
  border-bottom: 0.34rem solid transparent;
  border-left: 0.5rem solid white;
  content: '';
}

.brand__accent {
  color: var(--accent);
}
</style>
