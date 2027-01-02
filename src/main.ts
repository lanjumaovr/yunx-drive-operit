// SPDX-License-Identifier: AGPL-3.0-only
import screen from './screen.js';
const route = 'toolpkg:yunx_drive:ui:dashboard';
export function registerToolPkg() {
  const title = { zh: '云析助手', en: 'YunX Drive' };
  ToolPkg.registerUiRoute({ id: 'dashboard', route, runtime: 'compose_dsl', screen, params: {}, title });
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