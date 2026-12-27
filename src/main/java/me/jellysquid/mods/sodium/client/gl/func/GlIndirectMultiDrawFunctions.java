package me.jellysquid.mods.sodium.client.gl.func;

import org.lwjgl.opengl.ARBMultiDrawIndirect;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

public enum GlIndirectMultiDrawFunctions {
    CORE {
        @Override
        public void glMultiDrawArraysIndirect(int mode, ByteBuffer indirect, int primcount, int stride) {
            GL43.glMultiDrawArraysIndirect(mode, indirect, primcount, stride);
        }

        @Override
        public void glMultiDrawArraysIndirect(int mode, long indirect, int primcount, int stride) {
            GL43.glMultiDrawArraysIndirect(mode, indirect, primcount, stride);
        }

        @Override
        public void glMultiDrawElementsIndirect(int mode, int type, ByteBuffer indirect, int primcount, int stride) {
            GL43.glMultiDrawElementsIndirect(mode, type, indirect, primcount, stride);
        }

        @Override
        public void glMultiDrawElementsIndirect(int mode, int type, long indirect, int primcount, int stride) {
            GL43.glMultiDrawElementsIndirect(mode, type, indirect, primcount, stride);
        }
    },
    ARB {
        @Override
        public void glMultiDrawArraysIndirect(int mode, ByteBuffer indirect, int primcount, int stride) {
            ARBMultiDrawIndirect.glMultiDrawArraysIndirect(mode, indirect, primcount, stride);
        }

        @Override
        public void glMultiDrawArraysIndirect(int mode, long indirect, int primcount, int stride) {
            ARBMultiDrawIndirect.glMultiDrawArraysIndirect(mode, indirect, primcount, stride);
        }

        @Override
        public void glMultiDrawElementsIndirect(int mode, int type, ByteBuffer indirect, int primcount, int stride) {
            ARBMultiDrawIndirect.glMultiDrawElementsIndirect(mode, type, indirect, primcount, stride);
        }

        @Override
        public void glMultiDrawElementsIndirect(int mode, int type, long indirect, int primcount, int stride) {
            ARBMultiDrawIndirect.glMultiDrawElementsIndirect(mode, type, indirect, primcount, stride);
        }
    },
    UNSUPPORTED {
        @Override
        public void glMultiDrawArraysIndirect(int mode, ByteBuffer indirect, int primcount, int stride) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void glMultiDrawArraysIndirect(int mode, long indirect, int primcount, int stride) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void glMultiDrawElementsIndirect(int mode, int type, ByteBuffer indirect, int primcount, int stride) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void glMultiDrawElementsIndirect(int mode, int type, long indirect, int primcount, int stride) {
            throw new UnsupportedOperationException();
        }
    };

    public static GlIndirectMultiDrawFunctions load(ContextCapabilities capabilities) {
        if (capabilities.OpenGL43) {
            return CORE;
        } else if (capabilities.GL_ARB_multi_draw_indirect && capabilities.GL_ARB_draw_indirect) {
            return ARB;
        } else {
            return UNSUPPORTED;
        }
    }

    public static boolean supportsIndexed(ContextCapabilities capabilities) {
        return capabilities.OpenGL43
            || (capabilities.GL_ARB_multi_draw_indirect
                && capabilities.GL_ARB_draw_indirect
                && capabilities.GL_ARB_draw_elements_base_vertex
                && capabilities.GL_ARB_base_instance);
    }

    public abstract void glMultiDrawArraysIndirect(int mode, ByteBuffer indirect, int primcount, int stride);
    public abstract void glMultiDrawArraysIndirect(int mode, long indirect, int primcount, int stride);
    public abstract void glMultiDrawElementsIndirect(int mode, int type, ByteBuffer indirect, int primcount, int stride);
    public abstract void glMultiDrawElementsIndirect(int mode, int type, long indirect, int primcount, int stride);
}
