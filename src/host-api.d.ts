// SPDX-License-Identifier: AGPL-3.0-only
// 2026-12-31: Minimal, project-maintained declarations for the host APIs this plugin uses.
// The Operit implementation is not bundled. These interfaces have no runtime output.

interface ComposeNode {
  readonly type?: string;
}

type ComposeAction = () => void | Promise<void>;

type LayoutOptions = {
  key?: string;
  weight?: number;
  fillMaxWidth?: boolean;
  fillMaxSize?: boolean;
  spacing?: number;
  padding?: number;
  paddingVertical?: number;
  paddingHorizontal?: number;
  horizontalAlignment?: 'center';
  verticalAlignment?: 'center';
  onLoad?: ComposeAction;
};

type BuildNode<Props> = (props: Props, children?: ComposeNode[]) => ComposeNode;

interface ComposeDslContext {
  UI: {
    Row: BuildNode<LayoutOptions>;
    Column: BuildNode<LayoutOptions>;
    LazyColumn: BuildNode<LayoutOptions>;
    Text: BuildNode<{ text: string; color?: unknown; fontSize?: number; fontWeight?: 'bold' | 'normal' }>;
    Card: BuildNode<LayoutOptions & { containerColor?: unknown }>;
    Surface: BuildNode<LayoutOptions & { shape: { cornerRadius: number }; containerColor: unknown; onClick: ComposeAction }>;
    Button: BuildNode<{ text: string; enabled: boolean; weight?: number; onClick: ComposeAction }>;
    TextField: BuildNode<{
      label: string; value: string; fillMaxWidth?: boolean; isPassword?: boolean;
      singleLine?: boolean; minLines?: number; maxLines?: number; onValueChange: (value: string) => void;
    }>;
    LinearProgressIndicator: BuildNode<{ fillMaxWidth?: boolean; progress?: number }>;
  };
  MaterialTheme: { colorScheme: Record<'onSurfaceVariant' | 'onSurface' | 'surfaceContainerLow' | 'primary' | 'surfaceVariant' | 'onPrimary', unknown> };
  useState<T>(key: string, initial: T): [T, (value: T) => void];
  useRef<T>(key: string, initial: T): { current: T };
  showToast(message: string): void;
  openFilePicker(options: {
    picker: 'document'; mimeTypes: string[]; allowMultiple: boolean; persistPermission: boolean;
  }): Promise<{ cancelled: boolean; files: { uri: string }[] }>;
}

declare const ToolPkg: {
  readResource(key: string, filename: string, cache: boolean): Promise<string>;
  registerUiRoute(route: {
    id: string; route: string; runtime: 'compose_dsl'; screen: (ctx: ComposeDslContext) => ComposeNode;
    params: Record<string, unknown>; title: Record<string, string>;
  }): void;
  registerNavigationEntry(entry: {
    id: string; route: string; surface: 'toolbox'; title: Record<string, string>; icon: unknown; order: number;
  }): void;
};

declare const Icons: { CloudDownload: unknown };

// Java classes and objects resolve dynamically in the host, not in the TypeScript compiler.
declare const Java: {
  type(name: string): any;
  getApplicationContext(): any;
  getCurrentActivity(): unknown;
  getActivity(): unknown;
  loadDex(path: string): unknown;
};

interface HttpResponseData {
  statusCode: number;
  content: unknown;
}

declare const Tools: {
  Files: {
    exists(path: string): Promise<{ exists: boolean }>;
    read(path: string): Promise<{ content: string }>;
    mkdir(path: string, recursive: boolean): Promise<unknown>;
    write(path: string, content: string, append: boolean): Promise<unknown>;
  };
  Net: {
    http(options: {
      url: string; method: 'GET' | 'POST'; headers: Record<string, string>; body?: string;
      follow_redirects: boolean; validateStatus: boolean; responseType: 'text';
    }): Promise<HttpResponseData>;
  };
};

declare const exports: Record<string, unknown>;
declare function complete(value: { success: true; result: unknown } | { success: false; message: string }): void;
declare function setTimeout(handler: () => unknown, delay: number): unknown;
