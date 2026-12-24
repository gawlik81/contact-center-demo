import { render, screen } from '@testing-library/react-native';

import { LOGO_CHEVRON_PATH, LOGO_STEM_PATH, LOGO_TEXT_PATH } from '@/shared/ui/logo-geometry';
import { Logo, themes } from '@/shared/ui';

const mockScheme = jest.fn<'light' | 'dark', []>(() => 'light');
jest.mock('react-native/Libraries/Utilities/useColorScheme', () => ({
  __esModule: true,
  default: () => mockScheme(),
}));

type JsonNode = { type: string; props: Record<string, unknown>; children: JsonNode[] | null };

/** `d` -> fill (#RRGGBB) of every SVG path rendered. */
function paths(): Record<string, string> {
  const found: Record<string, string> = {};
  const visit = (node: JsonNode | JsonNode[] | null) => {
    if (!node) return;
    if (Array.isArray(node)) return node.forEach(visit);
    if (node.type === 'RNSVGPath') {
      const payload = (node.props.fill as { payload: number }).payload;
      found[node.props.d as string] = `#${(payload & 0xffffff).toString(16).padStart(6, '0')}`;
    }
    node.children?.forEach(visit);
  };
  visit(screen.toJSON() as JsonNode | JsonNode[] | null);
  return found;
}

const hex = (value: string) => value.toLowerCase();

describe('Logo', () => {
  it.each(['light', 'dark'] as const)(
    'brand palette in the %s scheme: brand stem + brand orange, web geometry',
    async (scheme) => {
      mockScheme.mockReturnValue(scheme);
      await render(<Logo palette="brand" label="KMN Agent" />);

      expect(paths()).toEqual({
        [LOGO_STEM_PATH]: hex(themes[scheme].logoBrandStem),
        [LOGO_CHEVRON_PATH]: hex(themes[scheme].brandOrange),
      });
    },
  );

  it.each(['light', 'dark'] as const)(
    'app palette in the %s scheme: stem + accent chevron',
    async (scheme) => {
      mockScheme.mockReturnValue(scheme);
      await render(<Logo palette="app" variant="horizontal" label="KMN Agent" />);

      expect(paths()).toEqual({
        [LOGO_STEM_PATH]: hex(themes[scheme].logoStem),
        [LOGO_CHEVRON_PATH]: hex(themes[scheme].accent),
        [LOGO_TEXT_PATH]: hex(themes[scheme].logoStem),
      });
    },
  );

  it('the dark brand stem is white and differs from the light one (both schemes readable)', () => {
    expect(themes.dark.logoBrandStem).toBe('#FFFFFF');
    expect(themes.light.logoBrandStem).toBe('#0C2A36');
  });

  it('keeps the mark proportions (90.6 x 80) at the given height', async () => {
    await render(<Logo label="KMN Agent" size={40} testID="logo" />);

    expect(screen.getByTestId('logo')).toHaveStyle({
      height: 40,
      width: Math.round((40 * 90.6) / 80),
    });
  });

  it('never goes below the DESIGN.md minimum (mark 16, logotype 24)', async () => {
    await render(<Logo label="KMN Agent" size={8} testID="mark" />);
    expect(screen.getByTestId('mark')).toHaveStyle({ height: 16 });

    await render(<Logo label="KMN Agent" variant="horizontal" size={8} testID="logotype" />);
    expect(screen.getByTestId('logotype')).toHaveStyle({ height: 24 });
  });

  it('with a label it is one image for TalkBack', async () => {
    await render(<Logo label="KMN Agent" />);

    expect(screen.getByRole('image', { name: 'KMN Agent' })).toBeOnTheScreen();
  });

  it('without a label it is hidden (the name next to it is read instead)', async () => {
    await render(<Logo label={null} testID="logo" />);

    expect(screen.queryByRole('image')).toBeNull();
    expect(screen.queryByTestId('logo')).toBeNull();
    expect(screen.getByTestId('logo', { includeHiddenElements: true })).toBeOnTheScreen();
  });
});
