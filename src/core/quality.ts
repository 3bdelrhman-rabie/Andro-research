import type { SourceTierKey } from './types.ts';

export const TIER_WEIGHTS: Record<SourceTierKey, number> = {
  ground_truth: 1.0,
  institutional: 0.85,
  practitioner: 0.7,
  unknown: 0.6,
  commentary: 0.4,
};

const W_TIER = 0.35;
const W_UTILITY = 0.2;
const W_AUTHORITY = 0.25;
const W_CENTRALITY = 0.2;
export const RETRACTED_FLOOR = 0.05;

export function computeAuthorityScore(citationCount?: number): number {
  if (!citationCount || citationCount <= 0) return 0.5;
  const scaled = Math.log(1 + citationCount) / Math.log(10001);
  return Math.max(0.1, Math.min(1.0, scaled));
}

export function computeQualityScore(params: {
  sourceTier: SourceTierKey;
  utilityScore?: number;
  authorityScore?: number;
  centralityScore?: number;
  isRetracted: boolean;
}): number {
  if (params.isRetracted) return RETRACTED_FLOOR;

  let weightedSum = W_TIER * (TIER_WEIGHTS[params.sourceTier] ?? 0.6);
  let totalWeight = W_TIER;

  if (params.utilityScore !== undefined && params.utilityScore >= 0) {
    weightedSum += W_UTILITY * Math.max(0, Math.min(1, params.utilityScore / 18));
    totalWeight += W_UTILITY;
  }

  if (params.authorityScore !== undefined) {
    weightedSum += W_AUTHORITY * Math.max(0, Math.min(1, params.authorityScore));
    totalWeight += W_AUTHORITY;
  }

  if (params.centralityScore !== undefined) {
    weightedSum += W_CENTRALITY * Math.max(0, Math.min(1, params.centralityScore));
    totalWeight += W_CENTRALITY;
  }

  return Math.max(0, Math.min(1, weightedSum / totalWeight));
}
