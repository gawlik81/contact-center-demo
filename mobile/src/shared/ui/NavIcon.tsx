import type { ReactNode } from 'react';
import { View } from 'react-native';
import Svg, { Circle, Path } from 'react-native-svg';

export type NavIconName = 'status' | 'customers' | 'account';

export interface NavIconProps {
  name: NavIconName;
  color: string;
  /** Box in dp (24 in the tab bar); the drawing is on a 24 grid, so it scales evenly. */
  size?: number;
}

/**
 * Icons of the signed-in navigation (tab bar, empty states): authored outline drawings on a 24 grid
 * with one stroke width and round ends, so they read as one set. Decorative: the tab or text next
 * to the icon carries the name, so TalkBack skips the drawing.
 */
export function NavIcon({ name, color, size = 24 }: NavIconProps) {
  return (
    <View
      accessible={false}
      importantForAccessibility="no-hide-descendants"
      style={{ width: size, height: size }}
    >
      <Svg
        width={size}
        height={size}
        viewBox="0 0 24 24"
        fill="none"
        stroke={color}
        strokeWidth={1.75}
        strokeLinecap="round"
        strokeLinejoin="round"
      >
        {DRAWINGS[name]}
      </Svg>
    </View>
  );
}

const DRAWINGS: Record<NavIconName, ReactNode> = {
  // Headset: the agent at work, whose availability the status tab sets.
  status: (
    <>
      <Path d="M4 15v-3a8 8 0 0 1 16 0v3" />
      <Path d="M4 14.5h2a2 2 0 0 1 2 2v1.5a2 2 0 0 1-2 2a2 2 0 0 1-2-2z" />
      <Path d="M20 14.5h-2a2 2 0 0 0-2 2v1.5a2 2 0 0 0 2 2a2 2 0 0 0 2-2z" />
    </>
  ),
  // Two people: the customer base.
  customers: (
    <>
      <Circle cx={9} cy={8} r={3.25} />
      <Path d="M3 19.5c0-3.3 2.7-5.5 6-5.5s6 2.2 6 5.5" />
      <Path d="M15.5 4.9a3.25 3.25 0 0 1 0 6.2" />
      <Path d="M17.5 14.3c2 .6 3.5 2.6 3.5 5.2" />
    </>
  ),
  // A person in a circle: the signed-in agent's own account.
  account: (
    <>
      <Circle cx={12} cy={12} r={9} />
      <Circle cx={12} cy={10} r={3} />
      <Path d="M6.3 18.2c1.3-1.9 3.3-3 5.7-3s4.4 1.1 5.7 3" />
    </>
  ),
};
