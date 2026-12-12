import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["test/**/*.test.ts"],
  },
  // Los tests de paridad leen archivos de android/ (las fotos fijas de los prompts y constantes
  // de Kotlin) con imports `?raw`, fuera de backend/.
  server: { fs: { allow: [".."] } },
});
