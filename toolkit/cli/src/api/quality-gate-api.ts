/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

import type { FetchAPI } from '../clients/quality-gate-api';

import { Configuration, QualityGateApi } from '../clients/quality-gate-api';
import { createFetchWithRetry } from './fetch-with-retry';

export const getQualityGateApi = (baseUrl: string): QualityGateApi =>
  new QualityGateApi(new Configuration({ basePath: baseUrl, fetchApi: createFetchWithRetry() as FetchAPI }));
