"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.registerToolPkg = registerToolPkg;
// SPDX-License-Identifier: AGPL-3.0-only
const screen_js_1 = __importDefault(require("./screen.js"));
const route = 'toolpkg:yunx_drive:ui:dashboard';
function registerToolPkg() {
    const title = { zh: '云析助手', en: 'YunX Drive' };
    ToolPkg.registerUiRoute({ id: 'dashboard', route, runtime: 'compose_dsl', screen: screen_js_1.default, params: {}, title });
    ToolPkg.registerNavigationEntry({
        id: 'yunx_drive_toolbox',
        route,
        surface: 'toolbox',
        title,
        icon: Icons.CloudDownload,
        order: 212,
    });
    // Open the same dashboard directly from the host's main sidebar.
    ToolPkg.registerNavigationEntry({
        id: 'yunx_drive_sidebar',
        route,
        surface: 'main_sidebar_plugins',
        title,
        icon: Icons.CloudDownload,
        order: 212,
    });
}
