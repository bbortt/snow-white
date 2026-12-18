/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

import { describe, expect, test } from 'bun:test';
import { join, resolve } from 'node:path';

import { configFileBaseDir } from './base-dir';

describe('configFileBaseDir', () => {
  test('falls back to the working directory without a config file', () => {
    expect(configFileBaseDir(undefined)).toBe('.');
  });

  test('resolves to the working directory when the config file lives there', () => {
    expect(configFileBaseDir(resolve('.snow-whiterc.json'))).toBe('.');
  });

  test("resolves to the config file's directory relative to the working directory", () => {
    expect(configFileBaseDir(resolve('..', '..', '.snow-whiterc.json'))).toBe(join('..', '..'));
    expect(configFileBaseDir(resolve('nested', '.snow-whiterc.json'))).toBe('nested');
  });
});
