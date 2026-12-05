#version 460 core
uniform sampler2D sourceDepth;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 sourceSize = textureSize(sourceDepth, 0);
    ivec2 destinationSize = max(sourceSize / 2, ivec2(1));
    ivec2 start = pixel * sourceSize / destinationSize;
    ivec2 end = (pixel + 1) * sourceSize / destinationSize;
    float depth = 0.0;
    for (int y = start.y; y < end.y; ++y)
        for (int x = start.x; x < end.x; ++x)
            depth += texelFetch(sourceDepth, ivec2(x, y), 0).r;
    ivec2 extent = end - start;
    gl_FragDepth = depth / float(extent.x * extent.y);
}
