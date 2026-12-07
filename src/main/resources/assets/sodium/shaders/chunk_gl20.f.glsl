#version 110

varying vec4 v_Color; // The interpolated vertex color
varying vec2 v_TexCoord; // The interpolated block texture coordinates
varying vec2 v_LightCoord; // The interpolated light map texture coordinates

uniform sampler2D u_BlockTex; // The block texture sampler
uniform sampler2D u_LightTex; // The light map texture sampler

#ifdef USE_FOG
varying float v_FragDistance;
uniform vec4 u_FogColor; // The color of the fog
#endif

#ifdef USE_FOG_EXP
uniform float u_FogDensity;

// e^(-(density * c))
float getFogFactor() {
    return exp(-(v_FragDistance * u_FogDensity));
}
#endif

#ifdef USE_FOG_EXP2
uniform float u_FogDensity;

// e^(-(density * c)^2)
float getFogFactor() {
    float dist = v_FragDistance * u_FogDensity;
    return exp(-(dist * dist));
}
#endif

#ifdef USE_FOG_LINEAR
uniform float u_FogLength; // FogStart - FogEnd
uniform float u_FogEnd;

// (end - dist) / (end - start)
float getFogFactor() {
    return (u_FogEnd - v_FragDistance) / u_FogLength;
}
#endif

void main() {
    // Block texture sample
    vec4 sampleBlockTex = texture2D(u_BlockTex, v_TexCoord);

    // Light map texture sample
    vec4 sampleLightTex = texture2D(u_LightTex, v_LightCoord);

    // Blend the colors from both textures and the vertex itself
    // LiteOptimizer: vanilla's fixed-function order — GL_MODULATE on unit 0 (colour * block texture),
    // then GL_MODULATE on unit 1 (* lightmap)
    vec4 diffuseColor = (v_Color * sampleBlockTex) * sampleLightTex;

#ifdef USE_FOG
    float fogFactor = clamp(getFogFactor(), 0.0, 1.0);

    gl_FragColor = mix(u_FogColor, diffuseColor, fogFactor);
    gl_FragColor.a = diffuseColor.a;
#else
    // No fog is being used, so the fragment color is just that of the blended texture color
    gl_FragColor = diffuseColor;
#endif
}
