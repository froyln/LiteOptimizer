package dev.froyln.liteoptimizer.boot;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

import org.apache.commons.io.IOUtils;

import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;

/**
 * Bounded parallel preloader for blockstate and model JSON files during {@code ModelBakery}
 * startup/reload. Any missing or malformed resource is silently omitted so vanilla's main-thread
 * loop handles and logs it identically.
 */
public final class ModelBakeryPreloader {
    private static final int MAX_PARENT_WAVES = 4;

    private final ConcurrentHashMap<ResourceLocation, ModelBlockDefinition> blockDefs =
            new ConcurrentHashMap<ResourceLocation, ModelBlockDefinition>();
    private final ConcurrentHashMap<ResourceLocation, ModelBlock> models =
            new ConcurrentHashMap<ResourceLocation, ModelBlock>();
    private final Object resourceOpenLock = new Object();

    public void preloadBlockStates(IResourceManager resourceManager, Collection<ResourceLocation> blockstateLocations) {
        if (resourceManager == null || blockstateLocations == null || blockstateLocations.isEmpty()) {
            return;
        }
        Set<ResourceLocation> unique = new LinkedHashSet<ResourceLocation>(blockstateLocations);
        List<ResourceLocation> work = new ArrayList<ResourceLocation>(unique.size());
        for (ResourceLocation loc : unique) {
            if (loc != null && !this.blockDefs.containsKey(loc)) {
                work.add(loc);
            }
        }
        if (work.isEmpty()) {
            return;
        }
        final boolean serializeOpen = !Config.isActive(Option.RESOURCE_PACK_CACHE);
        runParallel(work, new Task() {
            @Override
            public void run(ResourceLocation blockstateLoc) {
                loadOneBlockState(resourceManager, blockstateLoc, serializeOpen);
            }
        });
    }

    public ModelBlockDefinition takeBlockDefinition(ResourceLocation blockstateLoc) {
        return blockstateLoc == null ? null : this.blockDefs.remove(blockstateLoc);
    }

    public void preloadModels(IResourceManager resourceManager, Collection<ResourceLocation> modelLocations) {
        if (resourceManager == null || modelLocations == null || modelLocations.isEmpty()) {
            return;
        }
        final boolean serializeOpen = !Config.isActive(Option.RESOURCE_PACK_CACHE);
        Set<ResourceLocation> wave = new LinkedHashSet<ResourceLocation>();
        for (ResourceLocation loc : modelLocations) {
            if (isLoadableModelLocation(loc) && !this.models.containsKey(loc)) {
                wave.add(loc);
            }
        }
        for (int depth = 0; depth <= MAX_PARENT_WAVES && !wave.isEmpty(); depth++) {
            final Set<ResourceLocation> nextWave = ConcurrentHashMap.newKeySet();
            final boolean collectParents = depth < MAX_PARENT_WAVES;
            List<ResourceLocation> work = new ArrayList<ResourceLocation>(wave);
            runParallel(work, new Task() {
                @Override
                public void run(ResourceLocation modelLoc) {
                    ModelBlock model = loadOneModel(resourceManager, modelLoc, serializeOpen);
                    if (model != null && collectParents) {
                        ResourceLocation parent = model.getParentLocation();
                        if (isLoadableModelLocation(parent) && !models.containsKey(parent)) {
                            nextWave.add(parent);
                        }
                        Collection<ResourceLocation> overrides = model.getOverrideLocations();
                        if (overrides != null) {
                            for (ResourceLocation ov : overrides) {
                                if (isLoadableModelLocation(ov) && !models.containsKey(ov)) {
                                    nextWave.add(ov);
                                }
                            }
                        }
                    }
                }
            });
            wave = nextWave;
        }
    }

    public ModelBlock takeModel(ResourceLocation modelLoc) {
        return modelLoc == null ? null : this.models.remove(modelLoc);
    }

    public void clear() {
        this.blockDefs.clear();
        this.models.clear();
    }

    private static boolean isLoadableModelLocation(ResourceLocation loc) {
        return loc != null && !loc.getPath().startsWith("builtin/");
    }

    private static ResourceLocation toModelJsonLocation(ResourceLocation loc) {
        return new ResourceLocation(loc.getNamespace(), "models/" + loc.getPath() + ".json");
    }

    private void loadOneBlockState(IResourceManager resourceManager, ResourceLocation blockstateLoc, boolean serializeOpen) {
        List<IResource> resources = null;
        try {
            if (serializeOpen) {
                synchronized (this.resourceOpenLock) {
                    resources = resourceManager.getAllResources(blockstateLoc);
                }
            } else {
                resources = resourceManager.getAllResources(blockstateLoc);
            }
            if (resources == null || resources.isEmpty()) {
                return;
            }
            List<ModelBlockDefinition> defs = new ArrayList<ModelBlockDefinition>(resources.size());
            for (IResource res : resources) {
                InputStream stream = null;
                InputStreamReader reader = null;
                try {
                    stream = res.getInputStream();
                    reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
                    defs.add(ModelBlockDefinition.parseFromReader(reader));
                } finally {
                    IOUtils.closeQuietly(reader);
                    IOUtils.closeQuietly(stream);
                    IOUtils.closeQuietly(res);
                }
            }
            this.blockDefs.put(blockstateLoc, new ModelBlockDefinition(defs));
        } catch (Throwable ignored) {
            if (resources != null) {
                for (IResource res : resources) {
                    IOUtils.closeQuietly(res);
                }
            }
        }
    }

    private ModelBlock loadOneModel(IResourceManager resourceManager, ResourceLocation modelLoc, boolean serializeOpen) {
        IResource resource = null;
        InputStream stream = null;
        InputStreamReader reader = null;
        try {
            ResourceLocation jsonLoc = toModelJsonLocation(modelLoc);
            if (serializeOpen) {
                synchronized (this.resourceOpenLock) {
                    resource = resourceManager.getResource(jsonLoc);
                }
            } else {
                resource = resourceManager.getResource(jsonLoc);
            }
            if (resource == null) {
                return null;
            }
            stream = resource.getInputStream();
            reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
            ModelBlock model = ModelBlock.deserialize(reader);
            if (model != null) {
                model.name = modelLoc.toString();
                this.models.put(modelLoc, model);
            }
            return model;
        } catch (IOException ignored) {
            return null;
        } catch (RuntimeException ignored) {
            return null;
        } finally {
            IOUtils.closeQuietly(reader);
            IOUtils.closeQuietly(stream);
            IOUtils.closeQuietly(resource);
        }
    }

    private static void runParallel(List<ResourceLocation> work, Task task) {
        int total = work.size();
        if (total <= 1) {
            if (total == 1) {
                task.run(work.get(0));
            }
            return;
        }
        ThreadPoolExecutor pool = BootScheduler.getBootPool();
        CountDownLatch latch = new CountDownLatch(total);
        int submitted = 0;
        boolean rejected = false;
        for (int i = 0; i < total; i++) {
            final ResourceLocation item = work.get(i);
            if (rejected) {
                try {
                    task.run(item);
                } finally {
                    latch.countDown();
                }
                continue;
            }
            try {
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            task.run(item);
                        } finally {
                            latch.countDown();
                        }
                    }
                });
                submitted++;
            } catch (RejectedExecutionException e) {
                rejected = true;
                try {
                    task.run(item);
                } finally {
                    latch.countDown();
                }
            }
        }
        if (submitted > 0) {
            boolean interrupted = false;
            while (true) {
                try {
                    latch.await();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private interface Task {
        void run(ResourceLocation loc);
    }
}
