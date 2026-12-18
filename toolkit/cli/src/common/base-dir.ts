/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

import { dirname, relative } from 'node:path';

/**
 * Directory that paths read from a configuration file resolve against: the config file's own
 * directory, expressed relative to the working directory so logged paths stay short.
 */
export const configFileBaseDir = (configFilepath?: string): string =>
  configFilepath ? relative(process.cwd(), dirname(configFilepath)) || '.' : '.';
