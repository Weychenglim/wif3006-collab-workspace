import { test, expect } from "@playwright/test";

function attachErrorCollectors(page, allowedConsoleErrors = []) {
    const pageErrors = [];
    const consoleErrors = [];
    page.on("pageerror", (error) => pageErrors.push(String(error)));
    page.on("console", (msg) => {
        if (msg.type() !== "error") return;
        const text = msg.text();
        const url = msg.location()?.url || "";
        // auth.html probes /api/auth/me on initial load to detect an existing session cookie.
        if (url.endsWith("/api/auth/me") && /status of 401/i.test(text)) return;
        if (allowedConsoleErrors.some((pattern) => pattern.test(text))) return;
        consoleErrors.push(text);
    });
    return {
        assertClean() {
            expect(pageErrors, "Expected zero uncaught page errors").toEqual([]);
            expect(consoleErrors, "Expected zero unexpected console errors").toEqual([]);
        }
    };
}

function uniqueSuffix() {
    return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`;
}

async function registerUser(page, { username, email, displayName, password = "password123" }) {
    await page.goto("/auth.html");
    const form = page.locator("#register-form");
    await form.locator('input[name="username"]').fill(username);
    await form.locator('input[name="email"]').fill(email);
    await form.locator('input[name="displayName"]').fill(displayName);
    await form.locator('input[name="password"]').fill(password);
    await form.getByRole("button", { name: "Register & sign in" }).click();
    await expect(page.locator("#app-view")).toBeVisible();
    await expect(page.locator("#user-name")).toHaveText(displayName);
}

async function createWorkspace(page, name, viaEmptyPanel = false) {
    await page.locator(viaEmptyPanel ? "#empty-new-ws" : "#open-new-ws").click();
    const dialog = page.locator("#new-ws-dialog");
    await expect(dialog).toBeVisible();
    await dialog.locator('input[name="name"]').fill(name);
    await dialog.getByRole("button", { name: "Create" }).click();
    await expect(dialog).toBeHidden();
    await expect(page.locator("#user-role")).toContainText(name);
}

async function generateInvite(page, { targetRole = "MEMBER", maxUses = 1, expiresInHours = 24 } = {}) {
    await page.locator("#open-create-invite").click();
    const dialog = page.locator("#invite-dialog");
    await expect(dialog).toBeVisible();
    await dialog.locator('select[name="targetRole"]').selectOption(targetRole);
    await dialog.locator('input[name="maxUses"]').fill(String(maxUses));
    await dialog.locator('input[name="expiresInHours"]').fill(String(expiresInHours));
    await dialog.getByRole("button", { name: "Generate" }).click();
    await expect(dialog).toBeHidden();
    const statusText = await page.locator("#status").textContent();
    const match = statusText?.match(/JOIN-[A-Z0-9-]+/);
    expect(match, `Expected generated invite code in status: ${statusText}`).not.toBeNull();
    return match[0];
}

async function joinByInvite(page, code, viaEmptyPanel = false) {
    await page.locator(viaEmptyPanel ? "#empty-join-ws" : "#open-join").click();
    const dialog = page.locator("#join-dialog");
    await expect(dialog).toBeVisible();
    await dialog.locator('input[name="code"]').fill(code);
    await dialog.getByRole("button", { name: "Join" }).click();
    return dialog;
}

test.describe("Module 1 — Workspace & User Management (E2E)", () => {
    test("UC-1.1 login, demo quick-fill, invalid password, cookie reload, nav bar, and sign out", async ({ page }) => {
        const errors = attachErrorCollectors(page, [/status of 401/i]);

        await page.goto("/auth.html");
        await expect(page.locator("#guest-view")).toBeVisible();

        const nav = page.locator(".ui-module-nav");
        await expect(nav.getByRole("link", { name: "Workspace" })).toHaveAttribute("aria-current", "page");
        await expect(nav.getByRole("link", { name: "Channels" })).toBeVisible();
        await expect(nav.getByRole("link", { name: "Kanban Board" })).toBeVisible();
        await expect(nav.getByRole("link", { name: "Shared Documents" })).toBeVisible();

        // Invalid credentials show inline alert
        await page.locator("#login-id").fill("amy");
        await page.locator("#login-password").fill("wrong-password");
        await page.locator("#login-form").getByRole("button", { name: "Sign in" }).click();
        await expect(page.locator("#login-error")).toContainText(/invalid/i);

        // Demo quick-fill and successful login
        await page.getByRole("button", { name: "Amy (Owner)" }).click();
        await expect(page.locator("#login-id")).toHaveValue("amy");
        await expect(page.locator("#login-password")).toHaveValue("password123");
        await page.locator("#login-form").getByRole("button", { name: "Sign in" }).click();

        await expect(page.locator("#app-view")).toBeVisible();
        await expect(page.locator("#user-name")).toHaveText("Amy Tan");
        await expect(page.locator("#user-role")).toContainText("OWNER");
        await expect(page.locator("#workspace-select")).toBeVisible();

        // Session persists across reload via COLLAB_SESSION cookie
        await page.reload();
        await expect(page.locator("#app-view")).toBeVisible();
        await expect(page.locator("#user-name")).toHaveText("Amy Tan");

        // Sign out clears session across reload
        await page.locator("#logout-btn").click();
        await expect(page.locator("#guest-view")).toBeVisible();
        await page.reload();
        await expect(page.locator("#guest-view")).toBeVisible();

        errors.assertClean();
    });

    test("UC-1.2 registration, empty state, dialog Escape reset, create/rename/switch/archive workspace", async ({ page }) => {
        const errors = attachErrorCollectors(page);
        const suffix = uniqueSuffix();
        const wsA = `Alpha ${suffix}`;
        const wsARenamed = `Alpha Core ${suffix}`;
        const wsB = `Beta ${suffix}`;

        await registerUser(page, {
            username: `u1-${suffix}`.slice(0, 32),
            email: `u1-${suffix}@collab.local`,
            displayName: "Owner One"
        });
        await expect(page.locator("#no-workspace-panel")).toBeVisible();

        // Dialog Escape resets draft input cleanly
        await page.locator("#empty-new-ws").click();
        const newWsDialog = page.locator("#new-ws-dialog");
        await newWsDialog.locator('input[name="name"]').fill("Draft to discard");
        await page.keyboard.press("Escape");
        await expect(newWsDialog).toBeHidden();
        await page.locator("#empty-new-ws").click();
        await expect(newWsDialog.locator('input[name="name"]')).toHaveValue("");
        await newWsDialog.getByRole("button", { name: "Cancel" }).click();
        await expect(newWsDialog).toBeHidden();

        // Create Workspace A — sole owner Leave button is disabled
        await createWorkspace(page, wsA, true);
        await expect(page.locator("#members-panel")).toBeVisible();
        await expect(page.locator("#leave-ws-btn")).toBeDisabled();

        // Rename Workspace A
        await page.locator("#rename-ws-btn").click();
        const renameDialog = page.locator("#rename-ws-dialog");
        await expect(renameDialog.locator('input[name="name"]')).toHaveValue(wsA);
        await renameDialog.locator('input[name="name"]').fill(wsARenamed);
        await renameDialog.getByRole("button", { name: "Save name" }).click();
        await expect(page.locator("#user-role")).toContainText(wsARenamed);

        // Create Workspace B and switch between A and B
        await createWorkspace(page, wsB, false);
        const wsSelect = page.locator("#workspace-select");
        await wsSelect.selectOption({ label: wsARenamed });
        await expect(page.locator("#user-role")).toContainText(wsARenamed);
        await wsSelect.selectOption({ label: wsB });
        await expect(page.locator("#user-role")).toContainText(wsB);

        // Archive Workspace B via confirmation dialog
        await page.locator("#archive-ws-btn").click();
        const archiveDialog = page.locator("#archive-dialog");
        await expect(archiveDialog).toBeVisible();
        await archiveDialog.getByRole("button", { name: "Archive workspace" }).click();
        await expect(archiveDialog).toBeHidden();

        await expect(page.locator("#archived-notice")).toBeVisible();
        await expect(page.locator("#rename-ws-btn")).toBeHidden();
        await expect(page.locator("#archive-ws-btn")).toBeHidden();
        await expect(page.locator("#leave-ws-btn")).toBeHidden();
        await expect(page.locator("#open-add-member")).toBeHidden();
        await expect(page.locator("#open-create-invite")).toBeHidden();

        errors.assertClean();
    });

    test("UC-1.4 invite generate, copy, revoke confirm, redeem, exhausted and revoked refusals", async ({ browser }) => {
        const suffix = uniqueSuffix();
        const ownerCtx = await browser.newContext();
        const memberCtx = await browser.newContext();
        const thirdCtx = await browser.newContext();
        const ownerPage = await ownerCtx.newPage();
        const memberPage = await memberCtx.newPage();
        const thirdPage = await thirdCtx.newPage();

        const ownerErrors = attachErrorCollectors(ownerPage);
        const memberErrors = attachErrorCollectors(memberPage);
        const thirdErrors = attachErrorCollectors(thirdPage, [/status of 409/i]);

        try {
            await registerUser(ownerPage, {
                username: `inv1-${suffix}`.slice(0, 32),
                email: `inv1-${suffix}@collab.local`,
                displayName: "Invite Owner"
            });
            await createWorkspace(ownerPage, `Invite Lab ${suffix}`, true);

            const activeCode = await generateInvite(ownerPage, { targetRole: "MEMBER", maxUses: 1, expiresInHours: 24 });
            const activeRow = ownerPage.locator("#invites-body tr", { hasText: activeCode });
            await expect(activeRow).toContainText("0 / 1");
            await expect(activeRow).toContainText("ACTIVE");

            // Copy button updates status
            await activeRow.getByRole("button", { name: "Copy" }).click();
            await expect(ownerPage.locator("#status")).toContainText(activeCode);

            // Generate second invite and test Revoke confirmation Cancel then Confirm
            const revokableCode = await generateInvite(ownerPage, { targetRole: "GUEST", maxUses: 2, expiresInHours: 24 });
            const revokableRow = ownerPage.locator("#invites-body tr", { hasText: revokableCode });
            await revokableRow.getByRole("button", { name: "Revoke" }).click();
            const confirmDialog = ownerPage.locator("#confirm-dialog");
            await expect(confirmDialog).toBeVisible();
            await confirmDialog.getByRole("button", { name: "Cancel" }).click();
            await expect(revokableRow).toContainText("ACTIVE");

            await revokableRow.getByRole("button", { name: "Revoke" }).click();
            await confirmDialog.getByRole("button", { name: "Revoke invite" }).click();
            await expect(revokableRow).toContainText("REVOKED");

            // User 2 redeems single-use invite
            await registerUser(memberPage, {
                username: `inv2-${suffix}`.slice(0, 32),
                email: `inv2-${suffix}@collab.local`,
                displayName: "Invite Joiner"
            });
            const joinDialog2 = await joinByInvite(memberPage, activeCode, true);
            await expect(joinDialog2).toBeHidden();
            await expect(memberPage.locator("#user-role")).toContainText("MEMBER");

            // User 3 hits exhausted and revoked errors
            await registerUser(thirdPage, {
                username: `inv3-${suffix}`.slice(0, 32),
                email: `inv3-${suffix}@collab.local`,
                displayName: "Invite Latecomer"
            });
            const joinDialog3 = await joinByInvite(thirdPage, activeCode, true);
            await expect(joinDialog3).toBeVisible();
            await expect(thirdPage.locator("#join-error")).toContainText(/limit/i);

            await joinDialog3.locator('input[name="code"]').fill(revokableCode);
            await joinDialog3.getByRole("button", { name: "Join" }).click();
            await expect(thirdPage.locator("#join-error")).toContainText(/revoked/i);
            await joinDialog3.getByRole("button", { name: "Cancel" }).click();

            ownerErrors.assertClean();
            memberErrors.assertClean();
            thirdErrors.assertClean();
        } finally {
            await ownerCtx.close();
            await memberCtx.close();
            await thirdCtx.close();
        }
    });

    test("UC-1.3 RBAC UI scoping for OWNER, ADMIN, and MEMBER plus Remove and Leave confirmations", async ({ browser }) => {
        const suffix = uniqueSuffix();
        const ownerCtx = await browser.newContext();
        const memberCtx = await browser.newContext();
        const guestCtx = await browser.newContext();
        const ownerPage = await ownerCtx.newPage();
        const memberPage = await memberCtx.newPage();
        const guestPage = await guestCtx.newPage();

        const ownerErrors = attachErrorCollectors(ownerPage);
        const memberErrors = attachErrorCollectors(memberPage);
        const guestErrors = attachErrorCollectors(guestPage);

        const memberUsername = `rbac2-${suffix}`.slice(0, 32);
        const guestUsername = `rbac3-${suffix}`.slice(0, 32);

        try {
            await registerUser(ownerPage, {
                username: `rbac1-${suffix}`.slice(0, 32),
                email: `rbac1-${suffix}@collab.local`,
                displayName: "Rbac Owner"
            });
            await createWorkspace(ownerPage, `RBAC Team ${suffix}`, true);
            const code = await generateInvite(ownerPage, { targetRole: "MEMBER", maxUses: 2, expiresInHours: 24 });

            await registerUser(memberPage, {
                username: memberUsername,
                email: `${memberUsername}@collab.local`,
                displayName: "Rbac Second"
            });
            const joinDialog = await joinByInvite(memberPage, code, true);
            await expect(joinDialog).toBeHidden();

            // MEMBER view hides admin/owner controls; Leave button is enabled
            await expect(memberPage.locator("#invites-panel")).toBeHidden();
            await expect(memberPage.locator("#activity-panel")).toBeHidden();
            await expect(memberPage.locator("#open-add-member")).toBeHidden();
            await expect(memberPage.locator("#rename-ws-btn")).toBeHidden();
            await expect(memberPage.locator("#archive-ws-btn")).toBeHidden();
            await expect(memberPage.locator("#leave-ws-btn")).toBeEnabled();

            // Register third user so OWNER can add them via Add Member dialog
            await registerUser(guestPage, {
                username: guestUsername,
                email: `${guestUsername}@collab.local`,
                displayName: "Rbac Third"
            });

            // OWNER sees all 4 role options in Add Member dialog
            await ownerPage.locator("#open-add-member").click();
            const ownerAddOptions = await ownerPage.locator("#add-member-role option").allTextContents();
            expect(ownerAddOptions).toEqual(["MEMBER", "GUEST", "ADMIN", "OWNER"]);
            await ownerPage.locator("#add-member-form input[name='userId']").fill(guestUsername);
            await ownerPage.locator("#add-member-role").selectOption("GUEST");
            await ownerPage.locator("#add-member-form").getByRole("button", { name: "Add member" }).click();
            await expect(ownerPage.locator("#members-body tr", { hasText: "Rbac Third" })).toContainText("GUEST");

            // OWNER promotes User 2 to ADMIN
            await ownerPage.getByLabel("Role for Rbac Second").selectOption("ADMIN");
            await expect(ownerPage.locator("#members-body tr", { hasText: "Rbac Second" })).toContainText("ADMIN");

            // User 2 reloads and sees ADMIN UI
            await memberPage.reload();
            await expect(memberPage.locator("#invites-panel")).toBeVisible();
            await expect(memberPage.locator("#activity-panel")).toBeVisible();
            await expect(memberPage.locator("#rename-ws-btn")).toBeHidden();
            await expect(memberPage.locator("#archive-ws-btn")).toBeHidden();

            // ADMIN sees only MEMBER and GUEST in Add Member dialog
            await memberPage.locator("#open-add-member").click();
            const adminAddOptions = await memberPage.locator("#add-member-role option").allTextContents();
            expect(adminAddOptions).toEqual(["MEMBER", "GUEST"]);
            await memberPage.locator("#add-member-dialog").getByRole("button", { name: "Cancel" }).click();

            // ADMIN cannot change OWNER role (no select in owner's row)
            const ownerRow = memberPage.locator("#members-body tr", { hasText: "Rbac Owner" });
            await expect(ownerRow.locator("select")).toHaveCount(0);

            // ADMIN changes User 3 from GUEST to MEMBER and removes via confirm dialog (Cancel then Confirm)
            await memberPage.getByLabel("Role for Rbac Third").selectOption("MEMBER");
            await expect(memberPage.locator("#members-body tr", { hasText: "Rbac Third" })).toContainText("MEMBER");

            const guestRow = memberPage.locator("#members-body tr", { hasText: "Rbac Third" });
            await guestRow.getByRole("button", { name: "Remove" }).click();
            const confirmDialog = memberPage.locator("#confirm-dialog");
            await expect(confirmDialog).toBeVisible();
            await confirmDialog.getByRole("button", { name: "Cancel" }).click();
            await expect(guestRow).toBeVisible();

            await guestRow.getByRole("button", { name: "Remove" }).click();
            await confirmDialog.getByRole("button", { name: "Remove member" }).click();
            await expect(memberPage.locator("#members-body tr", { hasText: "Rbac Third" })).toHaveCount(0);

            // ADMIN leaves workspace via confirm dialog (Cancel then Confirm)
            await memberPage.locator("#leave-ws-btn").click();
            await expect(confirmDialog).toBeVisible();
            await confirmDialog.getByRole("button", { name: "Cancel" }).click();
            await expect(memberPage.locator("#members-panel")).toBeVisible();

            await memberPage.locator("#leave-ws-btn").click();
            await confirmDialog.getByRole("button", { name: "Leave workspace" }).click();
            await expect(memberPage.locator("#no-workspace-panel")).toBeVisible();

            ownerErrors.assertClean();
            memberErrors.assertClean();
            guestErrors.assertClean();
        } finally {
            await ownerCtx.close();
            await memberCtx.close();
            await guestCtx.close();
        }
    });

    test("UC-1.5 activity log filters (action, departed actor, date range, reset) and cross-module navigation", async ({ browser }) => {
        const suffix = uniqueSuffix();
        const ownerCtx = await browser.newContext();
        const departedCtx = await browser.newContext();
        const ownerPage = await ownerCtx.newPage();
        const departedPage = await departedCtx.newPage();

        const ownerErrors = attachErrorCollectors(ownerPage);
        const departedErrors = attachErrorCollectors(departedPage);
        const departedUsername = `act2-${suffix}`.slice(0, 32);

        try {
            await registerUser(ownerPage, {
                username: `act1-${suffix}`.slice(0, 32),
                email: `act1-${suffix}@collab.local`,
                displayName: "Activity Owner"
            });
            await createWorkspace(ownerPage, `Audit Space ${suffix}`, true);
            const code = await generateInvite(ownerPage, { targetRole: "MEMBER", maxUses: 1, expiresInHours: 24 });

            await registerUser(departedPage, {
                username: departedUsername,
                email: `${departedUsername}@collab.local`,
                displayName: "Departed Member"
            });
            const joinDialog = await joinByInvite(departedPage, code, true);
            await expect(joinDialog).toBeHidden();

            // Promote then let User 2 leave so they become a departed actor
            await ownerPage.reload();
            await ownerPage.getByLabel("Role for Departed Member").selectOption("ADMIN");
            await expect(ownerPage.locator("#members-body tr", { hasText: "Departed Member" })).toContainText("ADMIN");

            await departedPage.locator("#leave-ws-btn").click();
            await departedPage.locator("#confirm-dialog").getByRole("button", { name: "Leave workspace" }).click();
            await expect(departedPage.locator("#no-workspace-panel")).toBeVisible();

            // Reload owner page to see departed member in activity log
            await ownerPage.reload();
            await expect(ownerPage.locator("#activity-panel")).toBeVisible();

            // Filter by action type ROLE_CHANGED
            await ownerPage.locator("#filter-action").selectOption("ROLE_CHANGED");
            await ownerPage.locator("#refresh-activity").click();
            const roleRows = ownerPage.locator("#activity-body tr");
            await expect(roleRows).toHaveCount(1);
            await expect(roleRows.first()).toContainText("ROLE_CHANGED");

            // Reset filters, then filter by departed actor
            await ownerPage.locator("#reset-activity").click();
            await expect(ownerPage.locator("#filter-action")).toHaveValue("");
            await expect(ownerPage.locator("#activity-body tr").count()).resolves.toBeGreaterThanOrEqual(4);

            const departedOption = ownerPage.locator(`#filter-actor option[value="${departedUsername}"]`);
            await expect(departedOption).toHaveCount(1);
            await expect(departedOption).toContainText("(former)");
            await ownerPage.locator("#filter-actor").selectOption(departedUsername);
            await ownerPage.locator("#refresh-activity").click();
            await expect(ownerPage.locator("#activity-body tr")).toContainText(["MEMBER_LEFT", "MEMBER_JOINED_VIA_INVITE"]);

            // Future date range returns empty state; Reset restores entries
            await ownerPage.locator("#filter-from").fill("2099-01-01T00:00");
            await ownerPage.locator("#refresh-activity").click();
            await expect(ownerPage.locator("#activity-empty")).toBeVisible();

            await ownerPage.locator("#reset-activity").click();
            await expect(ownerPage.locator("#filter-from")).toHaveValue("");
            await expect(ownerPage.locator("#filter-actor")).toHaveValue("");
            await expect(ownerPage.locator("#activity-empty")).toBeHidden();

            // Cross-module navigation to Kanban Board and Shared Documents
            await ownerPage.locator(".ui-module-nav").getByRole("link", { name: "Kanban Board" }).click();
            await expect(ownerPage).toHaveURL(/\/$/);
            await expect(ownerPage.locator("#workspace")).toContainText(`Audit Space ${suffix}`);
            await expect(ownerPage.locator("#workspace-notice")).toBeHidden();

            await ownerPage.locator(".ui-module-nav").getByRole("link", { name: "Shared Documents" }).click();
            await expect(ownerPage).toHaveURL(/\/docs\.html$/);
            await expect(ownerPage.locator("h1")).toContainText("Shared Document Hub");

            ownerErrors.assertClean();
            departedErrors.assertClean();
        } finally {
            await ownerCtx.close();
            await departedCtx.close();
        }
    });
});
