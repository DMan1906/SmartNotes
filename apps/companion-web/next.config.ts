import type { NextConfig } from 'next';

const nextConfig: NextConfig = {
  output: 'standalone',
  transpilePackages: ['@smart-notes/shared-schema'],
};

export default nextConfig;
