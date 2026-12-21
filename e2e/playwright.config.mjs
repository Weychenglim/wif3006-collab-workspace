import { defineConfig } from "@playwright/test";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const baseURL = process.env.E2E_BASE_URL || "http://127.0.0.1:18080";

export default defineConfig({
    testDir: __dirname,
    testMatch: /.*\.spec\.mjs/,
    workers: 1,
    retries: 0,
    timeout: 30_000,
    use: {
        baseURL,
        trace: "retain-on-failure"
    },
    projects: [
        {
            name: "chromium",
            use: { browserName: "chromium" }
        }
    ],
    webServer: process.env.E2E_BASE_URL
        ? undefined
        : {
              command: "mvn -q spring-boot:run",
              cwd: path.resolve(__dirname, ".."),
              url: "http://127.0.0.1:18080/auth.html",
              reuseExistingServer: false,
              timeout: 120_000,
              env: {
                  ...process.env,
                  SERVER_PORT: "18080",
                  KANBAN_DB_URL: "jdbc:h2:mem:auth-e2e;DB_CLOSE_DELAY=-1"
              }
          }
});
