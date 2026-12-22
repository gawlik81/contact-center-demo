import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ThemeService } from './theme.service';

describe('ThemeService', () => {
  let prefersDark = false;

  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute('data-theme');
    vi.stubGlobal('matchMedia', () => ({
      matches: prefersDark,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    }));
    window.matchMedia = globalThis.matchMedia;
  });

  afterEach(() => {
    prefersDark = false;
    vi.unstubAllGlobals();
  });

  it('reads the stored mode and applies data-theme', () => {
    localStorage.setItem('kmn-theme', 'dark');
    const service = TestBed.inject(ThemeService);
    TestBed.tick();
    expect(service.mode()).toBe('dark');
    expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
  });

  it('resolves auto via prefers-color-scheme', () => {
    prefersDark = true;
    TestBed.inject(ThemeService);
    TestBed.tick();
    expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
  });

  it('persists and applies on setMode', () => {
    const service = TestBed.inject(ThemeService);
    service.setMode('light');
    TestBed.tick();
    expect(localStorage.getItem('kmn-theme')).toBe('light');
    expect(document.documentElement.getAttribute('data-theme')).toBe('light');
  });
});
