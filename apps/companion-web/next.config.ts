import type { NextConfig } from 'next';

const nextConfig: NextConfig = {
  transpilePackages: ['@smart-notes/shared-schema'],
};

export default nextConfig;
