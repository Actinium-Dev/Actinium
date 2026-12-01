// Matches Java float division for every signed byte without relying on shader division precision.
float decodeNormalByte(uint encoded) {
    int signedValue = int(encoded << 24u) >> 24;
    if (signedValue == 0) return 0.0;
    uint magnitude = uint(abs(signedValue));
    int highest = findMSB(magnitude);
    int exponent = highest - 7;
    uint numerator = magnitude << uint(30 - highest);
    uint mantissa = numerator / 127u;
    uint remainder = numerator - mantissa * 127u;
    if (remainder * 2u > 127u) mantissa++;
    if (mantissa == 0x1000000u) {
        mantissa >>= 1u;
        exponent++;
    }
    uint sign = signedValue < 0 ? 0x80000000u : 0u;
    return uintBitsToFloat(sign | (uint(exponent + 127) << 23u) | (mantissa & 0x7FFFFFu));
}

uvec2 normalWideProduct(uint a, uint b) {
    uint high, low;
    umulExtended(a, b, high, low);
    return uvec2(low, high);
}

int normalWideCompare(uvec2 a, uvec2 b) {
    if (a.y != b.y) return a.y < b.y ? -1 : 1;
    return a.x < b.x ? -1 : a.x > b.x ? 1 : 0;
}

// Rounds a positive value expressed in units of the smallest FP32 subnormal.
uint normalRoundTinyUnits(uint whole, int fractionHalf, bool hasFraction) {
    uint shift = uint(max(findMSB(whole) - 23, 0));
    if (shift == 0u) {
        if (fractionHalf > 0 || (fractionHalf == 0 && (whole & 1u) != 0u)) whole++;
        return whole;
    }
    uint kept = whole >> shift;
    uint dropped = whole & ((1u << shift) - 1u);
    uint midpoint = 1u << (shift - 1u);
    if (dropped > midpoint || (dropped == midpoint && (hasFraction || (kept & 1u) != 0u))) kept++;
    return kept << shift;
}

// Adds one exact 48-bit square to an already rounded positive FP32 tail, then rounds once.
uint normalTinySquareAdd(uint bits, uint tail) {
    if (bits == 0u) return tail;
    int exponent = int(bits >> 23u) - 127;
    if (exponent < -75) return tail;
    uint mantissa = (bits & 0x7FFFFFu) | 0x800000u;
    uvec2 product = normalWideProduct(mantissa, mantissa);
    uint shift = uint(-2 * exponent - 103);
    uint whole;
    uvec2 remainder;
    uvec2 midpoint;
    if (shift > 32u) {
        uint highShift = shift - 32u;
        whole = product.y >> highShift;
        remainder = uvec2(product.x, product.y & ((1u << highShift) - 1u));
        midpoint = uvec2(0u, 1u << (shift - 33u));
    } else if (shift == 32u) {
        whole = product.y;
        remainder = uvec2(product.x, 0u);
        midpoint = uvec2(0x80000000u, 0u);
    } else {
        whole = (product.x >> shift) | (product.y << (32u - shift));
        remainder = uvec2(product.x & ((1u << shift) - 1u), 0u);
        midpoint = uvec2(1u << (shift - 1u), 0u);
    }
    return normalRoundTinyUnits(tail + whole, normalWideCompare(remainder, midpoint),
        (remainder.x | remainder.y) != 0u);
}

// Avoids FTZ only where the ordinary squared-length operations can produce subnormal values.
uint normalTinySquaredBits(uvec3 absolute, bool fused) {
    uint z = normalTinySquareAdd(absolute.z, 0u);
    uint units;
    if (fused) {
        uint yz = normalTinySquareAdd(absolute.y, z);
        units = normalTinySquareAdd(absolute.x, yz);
    } else {
        uint y = normalTinySquareAdd(absolute.y, 0u);
        uint x = normalTinySquareAdd(absolute.x, 0u);
        uint yz = normalRoundTinyUnits(y + z, -1, false);
        units = normalRoundTinyUnits(x + yz, -1, false);
    }
    if (units < 0x800000u) return units;
    int highest = findMSB(units);
    uint mantissa = units >> uint(highest - 23);
    return (uint(highest - 22) << 23u) | (mantissa & 0x7FFFFFu);
}

// Compares the input with the exact square of the midpoint above a positive float candidate.
int normalSqrtMidpoint(uint mantissa, int exponent, uint candidate) {
    uint middle = (((candidate & 0x7FFFFFu) | 0x800000u) << 1u) + 1u;
    int candidateExponent = int(candidate >> 23u) - 127;
    uint shift = uint(exponent - 2 * candidateExponent + 25);
    uvec2 inputValue = uvec2(mantissa << shift, mantissa >> (32u - shift));
    return normalWideCompare(inputValue, normalWideProduct(middle, middle));
}

// Materializes the correctly rounded float sqrt required before JOML's separate float reciprocal.
float normalRoundedSqrt(float value) {
    uint bits = floatBitsToUint(value);
    uint mantissa = bits & 0x7FFFFFu;
    int exponent = int(bits >> 23u);
    if (exponent == 0) {
        int highest = findMSB(mantissa);
        mantissa <<= uint(23 - highest);
        exponent = highest - 149;
    } else {
        mantissa |= 0x800000u;
        exponent -= 127;
    }
    int parity = exponent & 1;
    float scaled = uintBitsToFloat((uint(parity + 127) << 23u) | (mantissa & 0x7FFFFFu));
    uint candidate = floatBitsToUint(sqrt(scaled));
    for (;;) {
        int upper = normalSqrtMidpoint(mantissa, parity, candidate);
        if (upper > 0 || (upper == 0 && (candidate & 1u) != 0u)) {
            candidate++;
            continue;
        }
        int lower = normalSqrtMidpoint(mantissa, parity, candidate - 1u);
        if (lower < 0 || (lower == 0 && (candidate & 1u) != 0u)) {
            candidate--;
            continue;
        }
        int rescale = (exponent - parity) / 2;
        return uintBitsToFloat(uint(int(candidate) + rescale * 0x800000));
    }
}

// Compares denominator * midpoint(candidate,nextFloat(candidate)) with the exact numerator 1.
int normalReciprocalMidpoint(uint mantissa, int exponent, uint candidate) {
    uint middle = (((candidate & 0x7FFFFFu) | 0x800000u) << 1u) + 1u;
    int candidateExponent = int(candidate >> 23u) - 127;
    uint shift = uint(47 - exponent - candidateExponent);
    uvec2 numerator = uvec2(0u, 1u << (shift - 32u));
    return normalWideCompare(normalWideProduct(mantissa, middle), numerator);
}

float normalRoundedReciprocal(float value) {
    uint bits = floatBitsToUint(value);
    uint mantissa = (bits & 0x7FFFFFu) | 0x800000u;
    int exponent = int(bits >> 23u) - 127;
    uint candidate = floatBitsToUint(1.0 / value);
    for (;;) {
        int upper = normalReciprocalMidpoint(mantissa, exponent, candidate);
        if (upper < 0 || (upper == 0 && (candidate & 1u) != 0u)) {
            candidate++;
            continue;
        }
        int lower = normalReciprocalMidpoint(mantissa, exponent, candidate - 1u);
        if (lower > 0 || (lower == 0 && (candidate & 1u) != 0u)) {
            candidate--;
            continue;
        }
        return uintBitsToFloat(candidate);
    }
}
